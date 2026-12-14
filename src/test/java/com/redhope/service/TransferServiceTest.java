package com.redhope.service;

import com.redhope.entity.*;
import com.redhope.enums.*;
import com.redhope.repository.*;
import com.redhope.repository.TransferRepository.Transfer;
import org.junit.jupiter.api.*;
import java.util.Optional;

import static com.redhope.service.TransferService.Action.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TransferServiceTest {
    TransferRepository repo = mock(TransferRepository.class);
    HospitalRepository hospitals = mock(HospitalRepository.class);
    BloodInventoryRepository stock = mock(BloodInventoryRepository.class);
    InventoryAdjustmentRepository audit = mock(InventoryAdjustmentRepository.class);
    UserRepository users = mock(UserRepository.class);
    TransferService service = new TransferService(repo, hospitals, stock, audit, users);
    BloodType type = BloodType.O_POSITIVE;
    BloodInventory source = new BloodInventory(), destination = new BloodInventory();
    Transfer current = new Transfer(9, 1, 2, type, 3, "REQUESTED", null, null, 0);

    @BeforeEach void setup() {
        source.setUnitsAvailable(5);
        source.setUnitsReserved(4);
        for (long id : new long[]{1,2,3}) {
            User actor = new User();
            actor.setId(id + 10);
            actor.setHospitalId(id);
            actor.setRole(Role.ROLE_HOSPITAL_ADMIN);
            actor.setStatus(UserStatus.ACTIVE);
            when(users.findByEmail("site"+id)).thenReturn(Optional.of(actor));
            Hospital h = new Hospital();
            h.setId(id);
            h.setStatus(HospitalStatus.ACTIVE);
            when(hospitals.findLockedById(id)).thenReturn(Optional.of(h));
            when(stock.findLockedStock(h,type)).thenReturn(Optional.of(id == 1 ? source : destination));
        }
        when(repo.lock(eq(9L),anyLong())).thenAnswer(call -> current);
        doAnswer(call -> {
            current = new Transfer(9,1,2,type,3,call.getArgument(1),call.getArgument(2),
                    call.getArgument(3),current.revision()+1);
            return null;
        }).when(repo).transition(any(),any(),any(),any());
    }

    void act(int site, TransferService.Action action) {
        service.act("site"+site,9,current.revision(),action,null,null,"Coordinated");
    }

    @Test void requestAndReceiveOnce() {
        when(repo.create(1,2,type,3)).thenReturn(9L);
        service.request("site2",1,type,3);
        verify(repo).record(9,0,12,2,"REQUEST",null,3,null,0);
        act(1,APPROVE);
        assertEquals(2,source.getUnitsAvailable());
        assertEquals(4,source.getUnitsReserved());
        assertThrows(IllegalArgumentException.class, () -> act(1,APPROVE));
        assertThrows(IllegalArgumentException.class, () -> act(2,SHIP));
        act(1,SHIP);
        assertEquals(0,destination.getUnitsAvailable());
        assertThrows(IllegalArgumentException.class, () -> act(1,CANCEL));
        assertThrows(IllegalArgumentException.class, () -> service.act("site1",9,2,RECEIVE,3,null,null));
        service.act("site2",9,2,RECEIVE,3,null,null);
        assertEquals("RECEIVED",current.state());
        assertThrows(IllegalArgumentException.class, () -> service.act("site2",9,2,RECEIVE,3,null,null));
        assertEquals(3,destination.getUnitsAvailable());
    }

    @Test void cancellationRequiresSender() {
        act(1,APPROVE);
        act(2,CANCEL);
        assertThrows(IllegalArgumentException.class, () -> act(1,SHIP));
        assertThrows(IllegalArgumentException.class, () -> act(2,CONFIRM_CANCEL));
        assertThrows(IllegalArgumentException.class, () -> service.act("site1",9,2,CONFIRM_CANCEL,null,null," "));
        assertEquals(2,source.getUnitsAvailable());
        act(1,CONFIRM_CANCEL);
        assertThrows(IllegalArgumentException.class, () -> act(1,CONFIRM_CANCEL));
        assertEquals(5,source.getUnitsAvailable());
    }

    @Test void shortageRequiresTwoMatchingReviewsAndReason() {
        act(1,APPROVE);
        act(1,SHIP);
        service.act("site2",9,2,RECEIVE,2,null,null);
        assertEquals("ISSUE",current.state());
        service.act("site1",9,3,REVIEW,null,1L,"Checked shipment");
        service.act("site2",9,4,REVIEW,null,2L,"Two usable");
        assertThrows(IllegalArgumentException.class, () -> service.act("site2",9,5,ADJUST,2,null,"Received"));
        service.act("site1",9,5,REVIEW,null,2L,"Agreed");
        assertThrows(IllegalArgumentException.class, () -> service.act("site1",9,6,ADJUST,1,null,"Received"));
        assertThrows(IllegalArgumentException.class, () -> service.act("site2",9,6,ADJUST,2,null," "));
        assertEquals(0,destination.getUnitsAvailable());
        service.act("site2",9,6,ADJUST,2,null,"Two usable");
        assertEquals(2,destination.getUnitsAvailable());
        assertEquals(2,source.getUnitsAvailable());
        verify(audit).save(argThat(a -> a.getNewUnits()==2 && a.getReason().equals("Two usable")));
        assertThrows(IllegalArgumentException.class, () -> service.act("site2",9,7,ADJUST,2,null,"Repeat"));
    }

    @Test void damageDoesNotRestore() {
        act(1,APPROVE);
        act(1,SHIP);
        service.act("site1",9,2,REPORT,null,null,"Damaged");
        assertThrows(IllegalArgumentException.class, () -> act(1,CONFIRM_CANCEL));
        assertEquals("ISSUE",current.state());
        assertEquals(2,source.getUnitsAvailable());
        assertEquals(0,destination.getUnitsAvailable());
    }

    @Test void invalidRequestsAndInsufficientStock() {
        assertThrows(IllegalArgumentException.class, () -> service.request("site1",1,type,1));
        assertThrows(IllegalArgumentException.class, () -> service.request("site2",1,type,0));
        assertThrows(IllegalArgumentException.class, () -> act(3,CANCEL));
        assertThrows(IllegalArgumentException.class, () -> act(2,APPROVE));
        source.setUnitsAvailable(2);
        assertThrows(IllegalArgumentException.class, () -> act(1,APPROVE));
        verify(stock,never()).saveAndFlush(any());
        assertEquals("REQUESTED",current.state());
    }
}
