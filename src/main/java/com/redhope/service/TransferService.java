package com.redhope.service;

import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import com.redhope.repository.TransferRepository.Transfer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@Transactional
public class TransferService {
    public enum Action { APPROVE, SHIP, CANCEL, CONFIRM_CANCEL, RECEIVE, REPORT, REVIEW, ADJUST }

    private final TransferRepository transfers;
    private final HospitalRepository hospitals;
    private final BloodInventoryRepository inventory;
    private final InventoryAdjustmentRepository adjustments;
    private final UserRepository users;

    public TransferService(TransferRepository transfers, HospitalRepository hospitals,
                           BloodInventoryRepository inventory, InventoryAdjustmentRepository adjustments,
                           UserRepository users) {
        this.transfers = transfers;
        this.hospitals = hospitals;
        this.inventory = inventory;
        this.adjustments = adjustments;
        this.users = users;
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Check transfer details and reload.");
    }

    private User admin(String email) {
        var user = users.findByEmail(email).orElseThrow(IllegalArgumentException::new);
        require(user.getRole() == Role.ROLE_HOSPITAL_ADMIN && user.getStatus() == UserStatus.ACTIVE
                && user.getHospitalId() != null);
        return user;
    }

    @Transactional(readOnly = true)
    public Map<String,Object> page(String email) {
        long site = admin(email).getHospitalId();
        var active = hospitals.findByStatusOrderByNameAsc(HospitalStatus.ACTIVE);
        require(active.stream().anyMatch(h -> h.getId() == site));
        Map<Long,List<Map<String,Object>>> events = new HashMap<>();
        for (var event : transfers.history(site)) {
            long id = ((Number) event.get("transfer_id")).longValue();
            events.computeIfAbsent(id, key -> new ArrayList<>()).add(event);
        }
        return Map.of("site", site, "sites", active, "transfers", transfers.list(site),
                "events", events, "types", BloodType.values());
    }

    private Hospital lock(long id) {
        var hospital = hospitals.findLockedById(id).orElseThrow(IllegalArgumentException::new);
        require(hospital.getStatus() == HospitalStatus.ACTIVE);
        return hospital;
    }

    public void request(String email, long sender, BloodType type, int units) {
        User actor = admin(email);
        long receiver = actor.getHospitalId();
        require(sender != receiver && units > 0 && type != null);
        lock(Math.min(sender, receiver));
        lock(Math.max(sender, receiver));
        long id = transfers.create(sender, receiver, type, units);
        transfers.record(id, 0, actor.getId(), receiver, "REQUEST", null, units, null, 0);
    }

    public void act(String email, long id, long revision, Action action, Integer quantity, Long choice, String note) {
        User actor = admin(email);
        long site = actor.getHospitalId();
        Transfer t = transfers.lock(id, site);
        boolean sender = site == t.sender();
        require((sender || site == t.receiver()) && revision == t.revision() && action != null);
        Hospital first = lock(Math.min(t.sender(), t.receiver()));
        Hospital second = lock(Math.max(t.sender(), t.receiver()));
        Hospital owner = first.getId() == site ? first : second;
        String state = t.state();
        Long from = t.senderChoice(), to = t.receiverChoice();
        int delta = 0;
        require(note == null || note.length() <= 500);
        if (action != Action.REVIEW) choice = null;
        if (action != Action.RECEIVE && action != Action.ADJUST && action != Action.REPORT) quantity = null;
        switch (action) {
            case APPROVE -> {
                require(sender && state.equals("REQUESTED"));
                delta = -t.units();
                state = "APPROVED";
            }
            case SHIP -> {
                require(sender && state.equals("APPROVED"));
                state = "SHIPPED";
            }
            case CANCEL -> {
                require(state.equals("REQUESTED") || state.equals("APPROVED"));
                state = state.equals("REQUESTED") ? "CANCELLED" : "CANCEL_PENDING";
            }
            case CONFIRM_CANCEL -> {
                require(sender && state.equals("CANCEL_PENDING") && documented(note));
                delta = t.units();
                state = "CANCELLED";
            }
            case RECEIVE -> {
                require(!sender && state.equals("SHIPPED") && quantity != null && quantity >= 0);
                if (quantity == t.units()) {
                    delta = t.units();
                    state = "RECEIVED";
                } else {
                    state = "ISSUE";
                }
            }
            case REPORT -> {
                require((state.equals("SHIPPED") || state.equals("RECEIVED")) && documented(note));
                require(quantity == null || quantity >= 0);
                state = "ISSUE";
            }
            case REVIEW -> {
                require(state.equals("ISSUE") && documented(note) && choice != null
                        && (choice == t.sender() || choice == t.receiver()));
                if (sender) from = choice;
                else to = choice;
            }
            case ADJUST -> {
                require(state.equals("ISSUE") && t.agreed(site) && documented(note) && quantity != null);
                delta = quantity;
                state = "RESOLVED";
            }
        }
        if (delta != 0 || action == Action.ADJUST) change(owner, actor, t, delta, action == Action.ADJUST ? note : null);
        transfers.transition(t, state, from, to);
        transfers.record(id, revision + 1, actor.getId(), site, action.name(), note, quantity, choice, delta);
    }

    private boolean documented(String note) {
        return note != null && !note.isBlank();
    }

    private void change(Hospital hospital, User actor, Transfer t, int delta, String reason) {
        var row = inventory.findLockedStock(hospital, t.type()).orElseGet(() -> {
            var empty = new BloodInventory();
            empty.setHospital(hospital);
            empty.setBloodType(t.type());
            return empty;
        });
        int before = row.getUnitsAvailable();
        long after = (long) before + delta;
        require(after >= 0 && after <= Integer.MAX_VALUE);
        row.setUnitsAvailable((int) after);
        row.setConfirmedAt(null);
        inventory.saveAndFlush(row);
        if (reason != null) {
            var entry = new InventoryAdjustment();
            entry.setHospital(hospital);
            entry.setActor(actor);
            entry.setBloodType(t.type());
            entry.setPreviousUnits(before);
            entry.setNewUnits((int) after);
            entry.setReason(reason.strip());
            adjustments.save(entry);
        }
    }
}
