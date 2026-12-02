package com.aimotor.claim.repository;

import com.aimotor.claim.model.CustomerVehicle;
import com.aimotor.claim.model.PendingRegistration;
import com.aimotor.claim.service.DatabaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Dang ky xe cho quet anh goc, luu trong SQLite (bang pending_registrations). */
@Repository
public class PendingRegistrationRepository {

    private final DatabaseService db;
    private final ObjectMapper om;

    public PendingRegistrationRepository(DatabaseService db, ObjectMapper om) {
        this.db = db;
        this.om = om;
    }

    public Optional<PendingRegistration> findById(String id) {
        if (id == null) return Optional.empty();
        try (var conn = db.newConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM pending_registrations WHERE id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Không tìm được đăng ký chờ trong SQLite.", e);
        }
    }

    public boolean existsByLicensePlate(String licensePlate) {
        try (var conn = db.newConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT 1 FROM pending_registrations WHERE license_plate = ?")) {
            ps.setString(1, licensePlate);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Không kiểm tra được đăng ký chờ theo biển số trong SQLite.", e);
        }
    }

    public List<PendingRegistration> findAll() {
        try (var conn = db.newConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM pending_registrations ORDER BY rowid DESC");
             ResultSet rs = ps.executeQuery()) {
            List<PendingRegistration> out = new ArrayList<>();
            while (rs.next()) out.add(mapRow(rs));
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Không đọc được danh sách đăng ký chờ từ SQLite.", e);
        }
    }

    public boolean deleteById(String id) {
        if (id == null) return false;
        try (var conn = db.newConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM pending_registrations WHERE id = ?")) {
            ps.setString(1, id);
            return ps.executeUpdate() > 0;
        } catch (Exception e) {
            throw new IllegalStateException("Không xóa được đăng ký chờ trong SQLite.", e);
        }
    }

    /** Ghi moi (id rong -> sinh UUID) hoac cap nhat theo id. */
    public PendingRegistration save(PendingRegistration p) {
        if (p.getId() == null || p.getId().isBlank()) p.setId(UUID.randomUUID().toString());
        if (p.getCreatedAt() == null) p.setCreatedAt(Instant.now());
        p.setUpdatedAt(Instant.now());
        try (var conn = db.newConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE pending_registrations SET owner_name = ?, owner_dob = ?, license_plate = ?,"
                    + " customer_phone = ?, vehicle_type = ?, brand = ?, model = ?, year = ?, color = ?,"
                    + " photo_paths = ?, status = ?, scan_error = ?, scan_note = ?, defects_json = ?,"
                    + " created_at = ?, updated_at = ? WHERE id = ?")) {
                bind(ps, p);
                ps.setString(17, p.getId());
                if (ps.executeUpdate() > 0) return p;
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO pending_registrations (owner_name, owner_dob, license_plate,"
                    + " customer_phone, vehicle_type, brand, model, year, color, photo_paths,"
                    + " status, scan_error, scan_note, defects_json, created_at, updated_at, id)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                bind(ps, p);
                ps.setString(17, p.getId());
                ps.executeUpdate();
            }
            return p;
        } catch (Exception e) {
            throw new IllegalStateException("Không lưu được đăng ký chờ xuống SQLite.", e);
        }
    }

    private void bind(PreparedStatement ps, PendingRegistration p) throws Exception {
        ps.setString(1, p.getOwnerName());
        ps.setString(2, p.getOwnerDateOfBirth() == null ? null : p.getOwnerDateOfBirth().toString());
        ps.setString(3, p.getLicensePlate());
        ps.setString(4, p.getCustomerPhone());
        ps.setString(5, p.getVehicleType());
        ps.setString(6, p.getBrand());
        ps.setString(7, p.getModel());
        ps.setInt(8, p.getYear());
        ps.setString(9, p.getColor());
        ps.setString(10, DatabaseService.toJson(om, p.getPhotoPaths()));
        ps.setString(11, p.getStatus());
        ps.setString(12, p.getScanError());
        ps.setString(13, p.getScanNote());
        ps.setString(14, DatabaseService.toJson(om, p.getDefects()));
        ps.setString(15, p.getCreatedAt() == null ? Instant.now().toString() : p.getCreatedAt().toString());
        ps.setString(16, p.getUpdatedAt() == null ? Instant.now().toString() : p.getUpdatedAt().toString());
    }

    private PendingRegistration mapRow(ResultSet rs) throws Exception {
        PendingRegistration p = new PendingRegistration();
        p.setId(rs.getString("id"));
        p.setOwnerName(rs.getString("owner_name"));
        String dob = rs.getString("owner_dob");
        p.setOwnerDateOfBirth(dob == null || dob.isBlank() ? null : LocalDate.parse(dob));
        p.setLicensePlate(rs.getString("license_plate"));
        p.setCustomerPhone(rs.getString("customer_phone"));
        p.setVehicleType(rs.getString("vehicle_type"));
        p.setBrand(rs.getString("brand"));
        p.setModel(rs.getString("model"));
        p.setYear(rs.getInt("year"));
        p.setColor(rs.getString("color"));
        p.setPhotoPaths(DatabaseService.stringList(om, rs.getString("photo_paths")));
        p.setStatus(rs.getString("status"));
        p.setScanError(rs.getString("scan_error"));
        p.setScanNote(rs.getString("scan_note"));
        String defectsJson = rs.getString("defects_json");
        p.setDefects(defectsJson == null || defectsJson.isBlank() ? List.of()
                : om.readValue(defectsJson, new com.fasterxml.jackson.core.type.TypeReference<List<CustomerVehicle.BaselineDefect>>() {}));
        String created = rs.getString("created_at");
        p.setCreatedAt(created == null || created.isBlank() ? Instant.now() : Instant.parse(created));
        String updated = rs.getString("updated_at");
        p.setUpdatedAt(updated == null || updated.isBlank() ? Instant.now() : Instant.parse(updated));
        return p;
    }
}
