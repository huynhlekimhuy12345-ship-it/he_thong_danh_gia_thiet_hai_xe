package com.aimotor.claim.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Dang ky xe dang CHO QUET anh goc (bang pending_registrations).
 * Luong: nguoi dung gui dang ky -> luu tam o day + AI quet anh goc o nen ->
 * xong thi chuong bao -> nguoi dung xem ket qua, bam Luu moi thanh ho so xe
 * that (CustomerVehicle). Quet khong dat thi ghi ly do o scanError.
 */
public class PendingRegistration {

    public static final String STATUS_SCANNING = "SCANNING";
    public static final String STATUS_SCAN_OK = "SCAN_OK";
    public static final String STATUS_SCAN_FAILED = "SCAN_FAILED";

    private String id;
    private String ownerName;
    private LocalDate ownerDateOfBirth;
    private String licensePlate;
    private String customerPhone;
    private String vehicleType;
    private String brand;
    private String model;
    private int year;
    private String color;

    /** Anh goc da luu tam (thu muc rieng cua dang ky cho nay). */
    private List<String> photoPaths = new ArrayList<>();

    /** SCANNING / SCAN_OK / SCAN_FAILED */
    private String status = STATUS_SCANNING;

    /** Ly do quet khong dat (tieng Viet, hien cho nguoi dung). */
    private String scanError;

    /** Nhan xet cua AI sau khi quet. */
    private String scanNote;

    /** Loi co san AI phat hien khi quet (chi co khi SCAN_OK). */
    private List<CustomerVehicle.BaselineDefect> defects = new ArrayList<>();

    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    public PendingRegistration() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) { this.ownerName = ownerName; }
    public LocalDate getOwnerDateOfBirth() { return ownerDateOfBirth; }
    public void setOwnerDateOfBirth(LocalDate ownerDateOfBirth) { this.ownerDateOfBirth = ownerDateOfBirth; }
    public String getLicensePlate() { return licensePlate; }
    public void setLicensePlate(String licensePlate) { this.licensePlate = licensePlate; }
    public String getCustomerPhone() { return customerPhone; }
    public void setCustomerPhone(String customerPhone) { this.customerPhone = customerPhone; }
    public String getVehicleType() { return vehicleType; }
    public void setVehicleType(String vehicleType) { this.vehicleType = vehicleType; }
    public String getBrand() { return brand; }
    public void setBrand(String brand) { this.brand = brand; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public int getYear() { return year; }
    public void setYear(int year) { this.year = year; }
    public String getColor() { return color; }
    public void setColor(String color) { this.color = color; }
    public List<String> getPhotoPaths() { return photoPaths; }
    public void setPhotoPaths(List<String> photoPaths) { this.photoPaths = photoPaths; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getScanError() { return scanError; }
    public void setScanError(String scanError) { this.scanError = scanError; }
    public String getScanNote() { return scanNote; }
    public void setScanNote(String scanNote) { this.scanNote = scanNote; }
    public List<CustomerVehicle.BaselineDefect> getDefects() { return defects; }
    public void setDefects(List<CustomerVehicle.BaselineDefect> defects) { this.defects = defects; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
