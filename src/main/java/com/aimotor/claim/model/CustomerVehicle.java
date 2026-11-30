package com.aimotor.claim.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Ho so xe goc cua khach hang (1 xe = 1 ho so), luu trong SQLite (bang customer_vehicles).
 * Ảnh goc cua xe duoc luu o day ngay khi mua bao hiem, lam "mau" de doi chieu
 * khi co thiet hai: dung loai xe, dung SDT, dung bien so moi duoc tham dinh.
 */
public class CustomerVehicle {

    private String id;

    /** Ten chu xe (ghi day du khi mua bao hiem) */
    private String ownerName;

    /** Ngay sinh chu xe (ghi ro khi mua bao hiem, dang yyyy-MM-dd) */
    private LocalDate ownerDateOfBirth;

    /** Bien so da chuan hoa: viet hoa, bo khoang trang / dau gach / dau cham */
    private String licensePlate;

    /** SDT khach hang da chuan hoa: chi giu chu so */
    private String customerPhone;

    /** Loai xe: Sedan, SUV, Ban tai, Hatchback... */
    private String vehicleType;

    private String brand;
    private String model;
    private int year;

    /** Mau xe goc, VD: Trang, Den, Bac */
    private String color;

    /** Duong dan cac anh goc cua xe (chup luc mua bao hiem) */
    private List<String> baselinePhotoPaths = new ArrayList<>();

    /** Loi nho co san tren xe luc mua bao hiem, do AI quet anh goc phat hien.
     *  Luc tham dinh, cac loi nay KHONG tinh tien (chi tinh hu moi phat sinh). */
    private List<BaselineDefect> baselineDefects = new ArrayList<>();

    /** Nhan xet tom tat cua AI sau khi quet anh goc luc dang ky. */
    private String baselineScanNote;

    private Instant createdAt = Instant.now();

    public CustomerVehicle() {
    }

    /** 1 loi co san tren xe luc mua bao hiem (AI quet anh goc phat hien). */
    public static class BaselineDefect {
        private String partName;
        private String description;

        public BaselineDefect() {
        }

        public BaselineDefect(String partName, String description) {
            this.partName = partName;
            this.description = description;
        }

        public String getPartName() { return partName; }
        public void setPartName(String partName) { this.partName = partName; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }

    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) { this.ownerName = ownerName; }
    public LocalDate getOwnerDateOfBirth() { return ownerDateOfBirth; }
    public void setOwnerDateOfBirth(LocalDate ownerDateOfBirth) { this.ownerDateOfBirth = ownerDateOfBirth; }
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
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
    public List<String> getBaselinePhotoPaths() { return baselinePhotoPaths; }
    public void setBaselinePhotoPaths(List<String> baselinePhotoPaths) { this.baselinePhotoPaths = baselinePhotoPaths; }
    public List<BaselineDefect> getBaselineDefects() { return baselineDefects; }
    public void setBaselineDefects(List<BaselineDefect> baselineDefects) { this.baselineDefects = baselineDefects; }
    public String getBaselineScanNote() { return baselineScanNote; }
    public void setBaselineScanNote(String baselineScanNote) { this.baselineScanNote = baselineScanNote; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
