package com.aimotor.claim.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 1 moc trong lich su tinh trang xe: moi lan AI quet anh (dang ky luc mua bao
 * hiem, tham dinh thiet hai) hoac giam dinh vien sua tay deu ghi lai 1 moc,
 * de doi chieu tinh trang xe theo thoi gian. Luu trong SQLite
 * (bang vehicle_condition_log).
 */
public class VehicleConditionLog {

    private String id;
    private String vehicleId;

    /** Bien so da chuan hoa (chi de truy van noi bo, hien thi luon che). */
    private String licensePlate;

    /** REGISTRATION (quet anh goc luc mua bao hiem) | ASSESSMENT (tham dinh) | MANUAL_EDIT (sua tay) */
    private String source;

    /** Tom tat tinh trang xe o moc nay. */
    private String summary;

    /** Chi tiet tung muc: loi co san / tung vet hu hai kem gia. */
    private List<String> details = new ArrayList<>();

    /** Ma ho so tham dinh lien quan (neu co). */
    private String claimId;

    private Instant createdAt = Instant.now();

    public VehicleConditionLog() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getVehicleId() { return vehicleId; }
    public void setVehicleId(String vehicleId) { this.vehicleId = vehicleId; }
    public String getLicensePlate() { return licensePlate; }
    public void setLicensePlate(String licensePlate) { this.licensePlate = licensePlate; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public List<String> getDetails() { return details; }
    public void setDetails(List<String> details) { this.details = details; }
    public String getClaimId() { return claimId; }
    public void setClaimId(String claimId) { this.claimId = claimId; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
