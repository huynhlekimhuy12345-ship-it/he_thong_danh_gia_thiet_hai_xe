package com.aimotor.claim.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Ket qua JSON Gemini tra ve (ep bang responseSchema) + cac truong tien do
 * BACKEND tu tinh tu bang gia (khong phai AI tra ve).
 *
 * QUY TAC KHOA GIA (08/12/2026): AI chi chon bo phan + muc do + action +
 * priceTier (0=min, 1=giua, 2=max), KHONG duoc ghi so tien. Cac truong tien
 * duoi day chi duoc backend dien (mergeConsensus/mergeComponents) tu bang gia
 * that theo dung dong xe + bang gia chi tiet — @JsonIgnore o setter chan
 * Jackson dien chung tu JSON AI tra ve (phong khi AI van gui kem tien).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class GeminiAssessmentResult {

    private Validation validation;
    private String assessmentSummary;
    private List<Damage> damages;
    /** Tong boi thuong do BACKEND tu tinh (tong cac vet), khong phai AI bao. */
    private long totalCompensationVnd;
    private boolean requiresHumanReview;
    private String humanReviewReason;
    /** Ghi chu ve qua trinh kiem chung (khong phai do AI tra ve): VD chay 5 lan, gia tung vet lay trung vi. */
    private String consensusNote;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Validation {
        private String status; // OK | NEEDS_MORE_INFO | REJECTED
        private List<String> issues;
        private List<String> missingPhotos;

        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public List<String> getIssues() { return issues; }
        public void setIssues(List<String> issues) { this.issues = issues; }
        public List<String> getMissingPhotos() { return missingPhotos; }
        public void setMissingPhotos(List<String> missingPhotos) { this.missingPhotos = missingPhotos; }
    }

    /** 1 chi tiet cau thanh bi hu trong 1 bo phan: SUA/THAY + nac gia (AI chon) + 3 khoan tien (backend tinh). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Component {
        private String name;
        /** SUA (go/son/han) hoac THAY (thay moi). */
        private String action;
        /** Nac gia AI chon trong khoang gia cua chi tiet: 0 = min, 1 = giua, 2 = max. */
        private int priceTier;
        /** Tien phu tung do BACKEND tu tinh theo nac priceTier, khong phai AI ghi. */
        private long partCostVnd;
        /** Tien cong do BACKEND tu tinh theo nac priceTier, khong phai AI ghi. */
        private long laborCostVnd;
        /** Tien son do BACKEND tu tinh theo nac priceTier, khong phai AI ghi. */
        private long paintCostVnd;
        private String note;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public int getPriceTier() { return priceTier; }
        public void setPriceTier(int priceTier) { this.priceTier = priceTier; }
        public long getPartCostVnd() { return partCostVnd; }
        @JsonIgnore
        public void setPartCostVnd(long partCostVnd) { this.partCostVnd = partCostVnd; }
        public long getLaborCostVnd() { return laborCostVnd; }
        @JsonIgnore
        public void setLaborCostVnd(long laborCostVnd) { this.laborCostVnd = laborCostVnd; }
        public long getPaintCostVnd() { return paintCostVnd; }
        @JsonIgnore
        public void setPaintCostVnd(long paintCostVnd) { this.paintCostVnd = paintCostVnd; }
        public String getNote() { return note; }
        public void setNote(String note) { this.note = note; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Damage {
        private String partName;
        private String observedCondition;
        private String matchedReferenceId;
        private String referenceComparisonNote;
        /** Muc do hu hai theo thang 10 muc: muc n = n x 10% (Muc 1: 1-10%, Muc 10: 91-100%). */
        private int severityLevel;
        /** Phan tram hu hai cua bo phan (0-100): lam ro muc do, nhat quan voi severityLevel. */
        private int damagePercent;
        /** Cac chi tiet cau thanh bi hu trong bo phan nay (dinh gia tung chi tiet). */
        private List<Component> components;
        /** Thiet hai gian tiep (mat zin, hu an can thao kiem tra...) - tham khao, khong tinh vao boi thuong. */
        private String indirectNote;
        /** Thoi gian nam xuong uoc tinh (ngay) cho vet nay. */
        private int repairDays;
        /** Tien vet do BACKEND tu tinh (tong cac chi tiet), khong phai AI ghi. */
        private long estimatedCostVnd;
        /** So lan chay trong 9 lan kiem chung thay vet nay (1-9) — bang chung AI
         *  cho kiem chung chat che, do BACKEND dien o mergeConsensus tu co nhom.
         *  KHONG co trong schema gui Gemini; @JsonIgnore o setter chan AI ghi de. */
        private int runsSeen;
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
        public List<Component> getComponents() { return components; }
        public void setComponents(List<Component> components) { this.components = components; }
        public String getIndirectNote() { return indirectNote; }
        public void setIndirectNote(String indirectNote) { this.indirectNote = indirectNote; }
        public int getRepairDays() { return repairDays; }
        public void setRepairDays(int repairDays) { this.repairDays = repairDays; }
        public long getEstimatedCostVnd() { return estimatedCostVnd; }
        @JsonIgnore
        public void setEstimatedCostVnd(long estimatedCostVnd) { this.estimatedCostVnd = estimatedCostVnd; }
        public int getRunsSeen() { return runsSeen; }
        @JsonIgnore
        public void setRunsSeen(int runsSeen) { this.runsSeen = runsSeen; }
        public double getConfidenceScore() { return confidenceScore; }
        public void setConfidenceScore(double confidenceScore) { this.confidenceScore = confidenceScore; }
    }

    public Validation getValidation() { return validation; }
    public void setValidation(Validation validation) { this.validation = validation; }
    public String getAssessmentSummary() { return assessmentSummary; }
    public void setAssessmentSummary(String assessmentSummary) { this.assessmentSummary = assessmentSummary; }
    public List<Damage> getDamages() { return damages; }
    public void setDamages(List<Damage> damages) { this.damages = damages; }
    public long getTotalCompensationVnd() { return totalCompensationVnd; }
    @JsonIgnore
    public void setTotalCompensationVnd(long totalCompensationVnd) { this.totalCompensationVnd = totalCompensationVnd; }
    public boolean isRequiresHumanReview() { return requiresHumanReview; }
    public void setRequiresHumanReview(boolean requiresHumanReview) { this.requiresHumanReview = requiresHumanReview; }
    public String getHumanReviewReason() { return humanReviewReason; }
    public void setHumanReviewReason(String humanReviewReason) { this.humanReviewReason = humanReviewReason; }
    public String getConsensusNote() { return consensusNote; }
    public void setConsensusNote(String consensusNote) { this.consensusNote = consensusNote; }
}
