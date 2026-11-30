package com.aimotor.claim.repository;

import com.aimotor.claim.model.VehicleConditionLog;
import com.aimotor.claim.service.DatabaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Lich su tinh trang xe theo tung moc quet anh, luu trong SQLite (bang vehicle_condition_log). */
@Repository
public class VehicleConditionLogRepository {

    private final DatabaseService db;
    private final ObjectMapper om;

    public VehicleConditionLogRepository(DatabaseService db, ObjectMapper om) {
        this.db = db;
        this.om = om;
    }

    /** Ghi 1 moc tinh trang moi (id rong -> sinh UUID). Chi ghi them, khong sua moc cu. */
    public VehicleConditionLog save(VehicleConditionLog entry) {
        if (entry.getId() == null || entry.getId().isBlank()) entry.setId(UUID.randomUUID().toString());
        if (entry.getCreatedAt() == null) entry.setCreatedAt(Instant.now());
        try (var conn = db.newConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO vehicle_condition_log (vehicle_id, license_plate, source,"
                     + " summary, details_json, claim_id, created_at, id)"
                     + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, entry.getVehicleId());
            ps.setString(2, entry.getLicensePlate());
            ps.setString(3, entry.getSource());
            ps.setString(4, entry.getSummary());
            ps.setString(5, DatabaseService.toJson(om, entry.getDetails()));
            ps.setString(6, entry.getClaimId());
            ps.setString(7, entry.getCreatedAt().toString());
            ps.setString(8, entry.getId());
            ps.executeUpdate();
            return entry;
        } catch (Exception e) {
            throw new IllegalStateException("Không ghi được lịch sử tình trạng xe xuống SQLite.", e);
        }
    }

    /** Lich su tinh trang cua 1 xe, moi nhat truoc. */
    public List<VehicleConditionLog> findByLicensePlateOrderByCreatedAtDesc(String licensePlate) {
        try (var conn = db.newConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM vehicle_condition_log WHERE license_plate = ?"
                     + " ORDER BY created_at DESC, id DESC")) {
            ps.setString(1, licensePlate);
            try (ResultSet rs = ps.executeQuery()) {
                List<VehicleConditionLog> out = new ArrayList<>();
                while (rs.next()) out.add(mapRow(rs));
                return out;
            }
        } catch (Exception e) {
            throw new IllegalStateException("Không đọc được lịch sử tình trạng xe từ SQLite.", e);
        }
    }

    private VehicleConditionLog mapRow(ResultSet rs) throws Exception {
        VehicleConditionLog e = new VehicleConditionLog();
        e.setId(rs.getString("id"));
        e.setVehicleId(rs.getString("vehicle_id"));
        e.setLicensePlate(rs.getString("license_plate"));
        e.setSource(rs.getString("source"));
        e.setSummary(rs.getString("summary"));
        e.setDetails(DatabaseService.stringList(om, rs.getString("details_json")));
        e.setClaimId(rs.getString("claim_id"));
        String created = rs.getString("created_at");
        e.setCreatedAt(created == null || created.isBlank() ? Instant.now() : Instant.parse(created));
        return e;
    }
}
