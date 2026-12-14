package com.redhope.repository;

import com.redhope.enums.BloodType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.util.List;

@Repository
public class TransferRepository {
    public record Transfer(long id, long sender, long receiver, BloodType type, int units,
                           String state, Long senderChoice, Long receiverChoice, long revision) {
        public boolean agreed(long hospital) {
            return Long.valueOf(hospital).equals(senderChoice) && senderChoice.equals(receiverChoice);
        }
    }

    private final JdbcTemplate db;

    public TransferRepository(JdbcTemplate db) {
        this.db = db;
    }

    public long create(long sender, long receiver, BloodType type, int units) {
        var keys = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement("""
                INSERT INTO hospital_transfers(sender_id, receiver_id, blood_type, units, state)
                VALUES (?, ?, ?, ?, 'REQUESTED')
                """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, sender);
            statement.setLong(2, receiver);
            statement.setString(3, type.name());
            statement.setInt(4, units);
            return statement;
        }, keys);
        return keys.getKey().longValue();
    }

    public List<Transfer> list(long hospital) {
        return db.query("SELECT * FROM hospital_transfers WHERE sender_id=? OR receiver_id=? ORDER BY id DESC",
                this::map, hospital, hospital);
    }

    public Transfer lock(long id, long hospital) {
        return db.query("""
            SELECT * FROM hospital_transfers WHERE id=? AND (sender_id=? OR receiver_id=?) FOR UPDATE
            """, this::map, id, hospital, hospital).stream().findFirst().orElseThrow(IllegalArgumentException::new);
    }

    private Transfer map(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Transfer(row.getLong("id"), row.getLong("sender_id"), row.getLong("receiver_id"),
                BloodType.valueOf(row.getString("blood_type")), row.getInt("units"), row.getString("state"),
                row.getObject("sender_choice", Long.class), row.getObject("receiver_choice", Long.class),
                row.getLong("revision"));
    }

    public void transition(Transfer t, String state, Long senderChoice, Long receiverChoice) {
        if (db.update("""
            UPDATE hospital_transfers SET state=?, sender_choice=?, receiver_choice=?, revision=revision+1
            WHERE id=? AND revision=?
            """, state, senderChoice, receiverChoice, t.id(), t.revision()) != 1) {
            throw new IllegalArgumentException();
        }
    }

    public void record(long id, long revision, long actor, long hospital, String operation,
                       String note, Integer quantity, Long choice, int delta) {
        db.update("""
            INSERT INTO transfer_events(transfer_id,revision,actor_id,hospital_id,operation,note,quantity,choice,stock_delta)
            VALUES (?,?,?,?,?,?,?,?,?)
            """, id, revision, actor, hospital, operation, note, quantity, choice, delta);
    }

    public List<java.util.Map<String,Object>> history(long hospital) {
        return db.queryForList("""
            SELECT e.* FROM transfer_events e JOIN hospital_transfers t ON e.transfer_id=t.id
            WHERE t.sender_id=? OR t.receiver_id=? ORDER BY e.transfer_id,e.revision
            """, hospital, hospital);
    }
}
