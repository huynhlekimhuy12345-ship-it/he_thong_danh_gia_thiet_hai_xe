package com.aimotor.claim.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Lich su 1 lan tham dinh ho so boi thuong (luu lai de doi soat), luu trong SQLite (bang claim_assessments). */
public class ClaimAssessment {

    private String id;

    /** Ma ho so, VD: CLM-20261119-4821 */
    private String claimId;

    private String licensePlate;
    private String customerPhone;
    private String vehicleId;

    /** Ten chu xe (copy tu ho so xe goc khi xac minh danh tinh xong, de hien tren ho so) */
    private String ownerName;

    /** OK | NEEDS_MORE_INFO | REJECTED */
    private String validationStatus;

    /** Cac van de AI phat hien (anh mo, khong phai xe, thieu goc...) */
    private List<String> validationIssues = new ArrayList<>();

    /** Cac goc anh con thieu theo checklist */
    private List<String> missingPhotos = new ArrayList<>();

    private IdentityCheck identityCheck;

    private List<DamageItem> damages = new ArrayList<>();

    /** Duong dan anh khach gui cua ho so nay, luu tren dia o storage/claims/<claimId>/ */
    private List<String> claimPhotoPaths = new ArrayList<>();

    private long totalCompensationVnd;

    /** Muc mien thuong da tru (VND/vu, theo cau hinh luc tham dinh). */
    private long deductibleVnd;

    /** So tien boi thuong thuc nhan de xuat = max(0, tong thiet hai - mien thuong). */
    private long netCompensationVnd;

    private boolean requiresHumanReview;
    private String humanReviewReason;

    private String assessmentSummary;

    /** Mo ta them cua khach ve vu viec (khong bat buoc), gui kem cho Gemini + luu vao kho mau. */
    private String customerNote;

    /** Ghi chu ve qua trinh kiem chung nhieu lan (luu xuong SQLite, cot consensus_note). */
    private String consensusNote;

    /** Danh sach thay doi so voi lan tham dinh truoc (JSON text): moi phan tu co partName, change (ADDED/REMOVED/CHANGED), old/new severityLevel, old/new money. Chi luu duoc khi da them cot changes_from_previous vao SQLite (DatabaseService + Repository) — xem ghi chu o ClaimAssessmentService.finishAssessment. */
    private String changesFromPrevious;
    /** Tong tien cua lan tham dinh truoc (de hien thi + tinh chenh lech). Chi luu duoc khi da them cot previous_total_vnd. */
    private long previousTotalVnd;
    /** true neu giam dinh vien da bam "Giu so cu" — giao dien hien tong cu thay vi tong moi. Chi luu duoc khi da them cot keep_previous_total. */
    private boolean keepPreviousTotal;

    /** true neu giam dinh vien da chinh sua thu cong cac vet/gia sau khi AI ra bao cao. */
    private boolean manuallyEdited;
    /** Nam san xuat cua xe (tu ho so xe goc) de tinh khau hao theo doi xe; 0 = chua co. */
    private int vehicleYear;
    /** % khau hao phu tung thay moi da tru vao cac vet Muc 10 = 100% (0 = khong tru). */
    private int depreciationPercent;
    /** Tong so tien khau hao da tru (VND) de hien ro so lieu tren bao cao. */
    private long depreciationAmountVnd;
    /** Phan khuc xe luc tham dinh: XE_SANG (ap bang gia xe sang) / PHO_THONG. */
    private String vehicleSegment;

    private Instant createdAt = Instant.now();

    public ClaimAssessment() {
    }

    /** Ket qua xac minh danh tinh xe: dung loai xe + dung SDT + dung bien so. */
    public static class IdentityCheck {
        private boolean plateMatch;
        private boolean phoneMatch;
        private boolean typeMatch;
        /** Co the null khi AI khong xac dinh duoc mau tu anh */
        private Boolean colorMatch;
        private boolean passed;
        private String reason;

        public boolean isPlateMatch() { return plateMatch; }
        public void setPlateMatch(boolean plateMatch) { this.plateMatch = plateMatch; }
        public boolean isPhoneMatch() { return phoneMatch; }
        public void setPhoneMatch(boolean phoneMatch) { this.phoneMatch = phoneMatch; }
        public boolean isTypeMatch() { return typeMatch; }
        public void setTypeMatch(boolean typeMatch) { this.typeMatch = typeMatch; }
        public Boolean getColorMatch() { return colorMatch; }
        public void setColorMatch(Boolean colorMatch) { this.colorMatch = colorMatch; }
        public boolean isPassed() { return passed; }
        public void setPassed(boolean passed) { this.passed = passed; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }

    /** 1 chi tiet cau thanh bi hu trong 1 vet: SUA/THAY + phu tung/cong/son (backend da chot nac). */
    public static class ComponentItem {
        private String name;
        /** SUA (go/son/han) hoac THAY (thay moi). */
        private String action;
        private long partCostVnd;
        private long laborCostVnd;
        private long paintCostVnd;
        private String note;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public long getPartCostVnd() { return partCostVnd; }
        public void setPartCostVnd(long partCostVnd) { this.partCostVnd = partCostVnd; }
        public long getLaborCostVnd() { return laborCostVnd; }
        public void setLaborCostVnd(long laborCostVnd) { this.laborCostVnd = laborCostVnd; }
        public long getPaintCostVnd() { return paintCostVnd; }
        public void setPaintCostVnd(long paintCostVnd) { this.paintCostVnd = paintCostVnd; }
        public String getNote() { return note; }
        public void setNote(String note) { this.note = note; }
    }

    public static class DamageItem {
        private String partName;
        private String observedCondition;
        private String matchedReferenceId;
        private String referenceComparisonNote;
        /** Muc do hu hai theo thang 10 muc: muc n = n x 10% (Muc 1: 1-10%, Muc 10: 91-100%). */
        private int severityLevel;
        /** Phan tram hu hai cua bo phan (0-100, 0 = chua co du lieu). */
        private int damagePercent;
        /** So lan chay trong 9 lan kiem chung thay vet nay (1-9, 0 = ho so cu/chua co)
         *  — bang chung AI cho kiem chung chat che, luu kem trong damages_json. */
        private int runsSeen;
        /** Cac chi tiet cau thanh bi hu (dinh gia tung chi tiet); rong = ho so cu/chua co. */
        private List<ComponentItem> components = new ArrayList<>();
        /** Thiet hai gian tiep (mat zin, hu an...) - tham khao, khong tinh vao boi thuong. */
        private String indirectNote;
        /** Thoi gian nam xuong uoc tinh (ngay); 0 = chua co. */
        private int repairDays;
        /** Cach sua de xuat theo bang gia (VD "Son dam", "Go + son", "Thay moi + son"). */
        private String repairMethod;
        /** Khoang chi phi dao dong cua o (bo phan x muc do) trong bang gia; 0 = chua co. */
        private long priceMinVnd;
        private long priceMaxVnd;
        private long estimatedCostVnd;
        private double confidenceScore;

        public String getPartName() { return partName; }
        public void setPartName(String partName) { this.partName = partName; }
        public String getObservedCondition() { return observedCondition; }
        public void setObservedCondition(String observedCondition) { this.observedCondition = observedCondition; }
        public String getMatchedReferenceId() { return matchedReferenceId; }
        public void setMatchedReferenceId(String matchedReferenceId) { this.matchedReferenceId = matchedReferenceId; }
        public String getReferenceComparisonNote() { return referenceComparisonNote; }
        public void setReferenceComparisonNote(String referenceComparisonNote) { this.referenceComparisonNote = referenceComparisonNote; }
        public int getSeverityLevel() { return severityLevel; }
        public void setSeverityLevel(int severityLevel) { this.severityLevel = severityLevel; }
        public int getDamagePercent() { return damagePercent; }
        public void setDamagePercent(int damagePercent) { this.damagePercent = damagePercent; }
        public int getRunsSeen() { return runsSeen; }
        public void setRunsSeen(int runsSeen) { this.runsSeen = runsSeen; }
        public List<ComponentItem> getComponents() { return components; }
        public void setComponents(List<ComponentItem> components) { this.components = components; }
        public String getIndirectNote() { return indirectNote; }
        public void setIndirectNote(String indirectNote) { this.indirectNote = indirectNote; }
        public int getRepairDays() { return repairDays; }
        public void setRepairDays(int repairDays) { this.repairDays = repairDays; }
        public String getRepairMethod() { return repairMethod; }
        public void setRepairMethod(String repairMethod) { this.repairMethod = repairMethod; }
        public long getPriceMinVnd() { return priceMinVnd; }
        public void setPriceMinVnd(long priceMinVnd) { this.priceMinVnd = priceMinVnd; }
        public long getPriceMaxVnd() { return priceMaxVnd; }
        public void setPriceMaxVnd(long priceMaxVnd) { this.priceMaxVnd = priceMaxVnd; }
        public long getEstimatedCostVnd() { return estimatedCostVnd; }
        public void setEstimatedCostVnd(long estimatedCostVnd) { this.estimatedCostVnd = estimatedCostVnd; }
        public double getConfidenceScore() { return confidenceScore; }
        public void setConfidenceScore(double confidenceScore) { this.confidenceScore = confidenceScore; }
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getClaimId() { return claimId; }
    public void setClaimId(String claimId) { this.claimId = claimId; }
    public String getLicensePlate() { return licensePlate; }
    public void setLicensePlate(String licensePlate) { this.licensePlate = licensePlate; }
    public String getCustomerPhone() { return customerPhone; }
    public void setCustomerPhone(String customerPhone) { this.customerPhone = customerPhone; }
    public String getVehicleId() { return vehicleId; }
    public void setVehicleId(String vehicleId) { this.vehicleId = vehicleId; }
    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) { this.ownerName = ownerName; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String validationStatus) { this.validationStatus = validationStatus; }
    public List<String> getValidationIssues() { return validationIssues; }
    public void setValidationIssues(List<String> validationIssues) { this.validationIssues = validationIssues; }
    public List<String> getMissingPhotos() { return missingPhotos; }
    public void setMissingPhotos(List<String> missingPhotos) { this.missingPhotos = missingPhotos; }
    public IdentityCheck getIdentityCheck() { return identityCheck; }
    public void setIdentityCheck(IdentityCheck identityCheck) { this.identityCheck = identityCheck; }
    public List<DamageItem> getDamages() { return damages; }
    public void setDamages(List<DamageItem> damages) { this.damages = damages; }
    public List<String> getClaimPhotoPaths() { return claimPhotoPaths; }
    public void setClaimPhotoPaths(List<String> claimPhotoPaths) { this.claimPhotoPaths = claimPhotoPaths; }
    public long getTotalCompensationVnd() { return totalCompensationVnd; }
    public void setTotalCompensationVnd(long totalCompensationVnd) { this.totalCompensationVnd = totalCompensationVnd; }
    public long getDeductibleVnd() { return deductibleVnd; }
    public void setDeductibleVnd(long deductibleVnd) { this.deductibleVnd = deductibleVnd; }
    public long getNetCompensationVnd() { return netCompensationVnd; }
    public void setNetCompensationVnd(long netCompensationVnd) { this.netCompensationVnd = netCompensationVnd; }
    public boolean isRequiresHumanReview() { return requiresHumanReview; }
    public void setRequiresHumanReview(boolean requiresHumanReview) { this.requiresHumanReview = requiresHumanReview; }
    public String getHumanReviewReason() { return humanReviewReason; }
    public void setHumanReviewReason(String humanReviewReason) { this.humanReviewReason = humanReviewReason; }
    public String getAssessmentSummary() { return assessmentSummary; }
    public void setAssessmentSummary(String assessmentSummary) { this.assessmentSummary = assessmentSummary; }
    public String getCustomerNote() { return customerNote; }
    public void setCustomerNote(String customerNote) { this.customerNote = customerNote; }
    public String getConsensusNote() { return consensusNote; }
    public void setConsensusNote(String consensusNote) { this.consensusNote = consensusNote; }
    public String getChangesFromPrevious() { return changesFromPrevious; }
    public void setChangesFromPrevious(String changesFromPrevious) { this.changesFromPrevious = changesFromPrevious; }
    public long getPreviousTotalVnd() { return previousTotalVnd; }
    public void setPreviousTotalVnd(long previousTotalVnd) { this.previousTotalVnd = previousTotalVnd; }
    public boolean isKeepPreviousTotal() { return keepPreviousTotal; }
    public void setKeepPreviousTotal(boolean keepPreviousTotal) { this.keepPreviousTotal = keepPreviousTotal; }
    public boolean isManuallyEdited() { return manuallyEdited; }
    public void setManuallyEdited(boolean manuallyEdited) { this.manuallyEdited = manuallyEdited; }
    public int getVehicleYear() { return vehicleYear; }
    public void setVehicleYear(int vehicleYear) { this.vehicleYear = vehicleYear; }
    public int getDepreciationPercent() { return depreciationPercent; }
    public void setDepreciationPercent(int depreciationPercent) { this.depreciationPercent = depreciationPercent; }
    public long getDepreciationAmountVnd() { return depreciationAmountVnd; }
    public void setDepreciationAmountVnd(long depreciationAmountVnd) { this.depreciationAmountVnd = depreciationAmountVnd; }
    public String getVehicleSegment() { return vehicleSegment; }
    public void setVehicleSegment(String vehicleSegment) { this.vehicleSegment = vehicleSegment; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
