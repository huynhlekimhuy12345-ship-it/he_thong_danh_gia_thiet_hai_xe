package com.aimotor.claim.service;

import com.aimotor.claim.dto.GeminiAssessmentResult;
import com.aimotor.claim.model.ClaimAssessment;
import com.aimotor.claim.model.CustomerVehicle;
import com.aimotor.claim.model.VehicleConditionLog;
import com.aimotor.claim.repository.ClaimAssessmentRepository;
import com.aimotor.claim.repository.VehicleConditionLogRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Dieu phoi toan bo quy trinh tham dinh:
 * 1. Xac minh danh tinh xe (bien so + SDT + loai xe) voi ho so goc.
 * 2. Kiem tra anh dau vao (so luong, dinh dang, do net).
 * 3. Goi Gemini (kem anh mau + anh goc + anh khach) va luu lich su.
 */
@Service
public class ClaimAssessmentService {

    private static final Logger log = LoggerFactory.getLogger(ClaimAssessmentService.class);

    private final VehicleService vehicleService;
    private final ReferenceLibraryService referenceService;
    private final ImagePreprocessingService imageService;
    private final ImageSharpnessService sharpnessService;
    private final GeminiService geminiService;
    private final ClaimAssessmentRepository repository;
    private final AppConfigService appConfigService;
    private final VerificationAuditService auditService;
    private final VehicleConditionLogRepository conditionLogRepository;
    private final PriceTableService priceTableService;
    private final ComponentTableService componentTableService;

    @Value("${app.assessment.min-photos:2}")
    private int minPhotos;

    @Value("${app.storage.claim-dir:./storage/claims}")
    private String claimDir;

    /** Luong chay AI o nen: gui ho so xong tra ve ngay (trang thai PROCESSING),
     *  Gemini chay o day, xong thi cap nhat ho so — giao dien hien chuong bao. */
    private final ExecutorService assessExecutor = Executors.newFixedThreadPool(2);

    @PreDestroy
    void shutdownExecutor() {
        assessExecutor.shutdownNow();
    }

    public ClaimAssessmentService(VehicleService vehicleService,
                                  ReferenceLibraryService referenceService,
                                  ImagePreprocessingService imageService,
                                  ImageSharpnessService sharpnessService,
                                  GeminiService geminiService,
                                  ClaimAssessmentRepository repository,
                                  AppConfigService appConfigService,
                                  VerificationAuditService auditService,
                                  VehicleConditionLogRepository conditionLogRepository,
                                  PriceTableService priceTableService,
                                  ComponentTableService componentTableService) {
        this.vehicleService = vehicleService;
        this.referenceService = referenceService;
        this.imageService = imageService;
        this.sharpnessService = sharpnessService;
        this.geminiService = geminiService;
        this.repository = repository;
        this.appConfigService = appConfigService;
        this.auditService = auditService;
        this.conditionLogRepository = conditionLogRepository;
        this.priceTableService = priceTableService;
        this.componentTableService = componentTableService;
    }

    /**
     * Dien cach sua de xuat + khoang chi phi dao dong cho 1 vet — U4 (10/12/2026):
     * phai lay tu DUNG NGUON GIA cua vet. Truoc day lay tu bang gia chung trong
     * khi tien vet tinh tu bang chi tiet / bang theo xe nen gia nam NGOAI dao
     * dong (VD den pha 55tr ma dao dong ghi 6,2–35,4tr).
     * - Co chi tiet: cach sua = hanh dong cua nhom chi tiet co tong tien lon
     *   nhat; dao dong = tong khoang cua cac chi tiet trong bang.
     * - Khong co chi tiet: dao dong lay tu bang theo xe (neu co) roi moi den
     *   bang gia chung — cung nguon voi tien vet.
     * - Cuoi cung mo rong dao dong de bao het gia thuc cua vet (gia tu bang
     *   theo xe co the vuot khoang bang chi tiet).
     */
    private void fillRepairInfo(ClaimAssessment.DamageItem item, boolean luxury, String modelKey) {
        try {
            String method = null;
            long min = 0;
            long max = 0;
            if (item.getComponents() != null && !item.getComponents().isEmpty()) {
                long thaySum = 0;
                long suaSum = 0;
                boolean anyPaint = false;
                String canon = priceTableService.canonicalPart(item.getPartName());
                for (ClaimAssessment.ComponentItem ci : item.getComponents()) {
                    long ct = ci.getPartCostVnd() + ci.getLaborCostVnd() + ci.getPaintCostVnd();
                    if ("THAY".equalsIgnoreCase(ci.getAction() == null ? "" : ci.getAction().trim())) {
                        thaySum += ct;
                    } else {
                        suaSum += ct;
                    }
                    if (ci.getPaintCostVnd() > 0) anyPaint = true;
                    long[] r = componentTableService.totalRange(canon, ci.getName(), ci.getAction(), luxury);
                    if (r != null) {
                        min += r[0];
                        max += r[1];
                    }
                }
                boolean thay = thaySum >= suaSum;
                method = thay ? (anyPaint ? "Thay mới + sơn" : "Thay mới")
                        : (anyPaint ? "Gò + sơn" : "Sửa");
                if (max <= 0) {
                    min = 0;
                    max = 0;
                }
            }
            if (method == null) {
                method = priceTableService.actionFor(item.getPartName(), item.getSeverityLevel(), luxury);
            }
            if (min <= 0 || max <= 0) {
                long[] modelAnchors = null;
                if (modelKey != null) {
                    String partKey = priceTableService.modelPartKey(item.getPartName());
                    if (partKey != null) {
                        modelAnchors = priceTableService.anchorsForModel(modelKey, partKey, item.getSeverityLevel());
                    }
                }
                if (modelAnchors != null) {
                    min = modelAnchors[0];
                    max = modelAnchors[2];
                } else {
                    long[] anchors = priceTableService.anchorsFor(item.getPartName(), item.getSeverityLevel(), luxury);
                    if (anchors != null) {
                        min = anchors[0];
                        max = anchors[2];
                    }
                }
            }
            long price = item.getEstimatedCostVnd();
            if (price > 0) {
                if (min <= 0 || price < min) min = price;
                if (max <= 0 || price > max) max = price;
            }
            item.setRepairMethod(method);
            if (min > 0 && max > 0) {
                item.setPriceMinVnd(min);
                item.setPriceMaxVnd(max);
            }
        } catch (Exception e) {
            log.warn("Khong dien duoc cach sua cho vet {}: {}", item.getPartName(), e.getMessage());
        }
    }

    public ClaimAssessment assess(String licensePlate, String customerPhone, String vehicleType,
                                  MultipartFile[] photos, String[] photoViewpoints, String customerNote) throws IOException {
        String plate = VehicleService.normalizePlate(licensePlate);
        String phone = VehicleService.normalizePhone(customerPhone);

        ClaimAssessment assessment = new ClaimAssessment();
        assessment.setClaimId(generateClaimId());
        assessment.setLicensePlate(plate);
        assessment.setCustomerPhone(phone);
        assessment.setCustomerNote(customerNote == null ? null : customerNote.trim());

        // ---- Buoc 1: xac minh danh tinh xe ----
        ClaimAssessment.IdentityCheck identity = new ClaimAssessment.IdentityCheck();
        assessment.setIdentityCheck(identity);
        var vehicleOpt = vehicleService.findByPlate(plate);
        if (vehicleOpt.isEmpty()) {
            identity.setPlateMatch(false);
            identity.setPassed(false);
            identity.setReason("Không tìm thấy hồ sơ xe có biển số " + plate
                    + ". Hãy đăng ký hồ sơ xe (kèm ảnh gốc) trước khi gửi thẩm định.");
            auditService.log("ASSESSMENT", plate, phone, vehicleType,
                    false, false, false, false, identity.getReason(), assessment.getClaimId());
            return saveRejected(assessment, "REJECTED",
                    List.of(identity.getReason()), List.of());
        }
        CustomerVehicle vehicle = vehicleOpt.get();
        assessment.setVehicleId(vehicle.getId());
        identity.setPlateMatch(true);
        identity.setPhoneMatch(phone.equals(vehicle.getCustomerPhone()));
        identity.setTypeMatch(vehicleType != null
                && vehicle.getVehicleType().equalsIgnoreCase(vehicleType.trim()));
        identity.setPassed(identity.isPlateMatch() && identity.isPhoneMatch() && identity.isTypeMatch());
        if (!identity.isPassed()) {
            StringBuilder reason = new StringBuilder("Thông tin không khớp với hồ sơ xe gốc: ");
            if (!identity.isPhoneMatch()) reason.append("SĐT không khớp. ");
            if (!identity.isTypeMatch()) reason.append("Loại xe không khớp (hồ sơ: ")
                    .append(vehicle.getVehicleType()).append("). ");
            reason.append("Chỉ xe đúng biển số + đúng SĐT + đúng loại xe mới được thẩm định.");
            identity.setReason(reason.toString());
            auditService.log("ASSESSMENT", plate, phone, vehicleType,
                    identity.isPlateMatch(), identity.isPhoneMatch(), identity.isTypeMatch(),
                    false, identity.getReason(), assessment.getClaimId());
            return saveRejected(assessment, "REJECTED", List.of(identity.getReason()), List.of());
        }
        identity.setReason("Khớp biển số, SĐT và loại xe với hồ sơ gốc. Màu gốc: " + vehicle.getColor() + ".");
        assessment.setOwnerName(vehicle.getOwnerName());
        auditService.log("ASSESSMENT", plate, phone, vehicleType,
                true, true, true, true, identity.getReason(), assessment.getClaimId());

        // ---- Buoc 2: kiem tra anh dau vao ----
        if (photos == null || photos.length == 0) {
            return saveRejected(assessment, "NEEDS_MORE_INFO",
                    List.of("Chưa có ảnh nào được gửi lên. Hãy chụp theo checklist: toàn bộ bên ngoài xe (trước, sau, sườn trái, sườn phải), cốp, biển số và cận cảnh từng vết."),
                    List.of("Ảnh toàn xe 4 góc", "Ảnh cốp", "Ảnh biển số", "Ảnh cận cảnh vết hư hại"));
        }
        if (photos.length < minPhotos) {
            return saveRejected(assessment, "NEEDS_MORE_INFO",
                    List.of("Chỉ có " + photos.length + " ảnh, cần ít nhất " + minPhotos
                            + " ảnh để đánh giá. Hãy bổ sung theo checklist."),
                    List.of("Ảnh toàn xe 4 góc", "Ảnh cốp", "Ảnh cận cảnh vết hư hại"));
        }
        List<String> customerBase64 = new ArrayList<>();
        List<String> blurryHints = new ArrayList<>();
        List<String> claimPhotoPaths = new ArrayList<>();
        for (int i = 0; i < photos.length; i++) {
            MultipartFile photo = photos[i];
            imageService.validateImage(photo);
            // Luu anh goc cua khach xuong dia truoc khi gui AI: storage/claims/<ma ho so>/<uuid>.jpg
            // (anh gui AI chi la ban resize, anh goc luu o day de doi soat sau nay)
            claimPhotoPaths.add(imageService.storeFile(photo, Paths.get(claimDir, assessment.getClaimId())));
            byte[] jpeg = imageService.toJpegBytes(photo);
            double sharpness = sharpnessService.score(jpeg);
            if (sharpnessService.isBlurry(sharpness)) {
                blurryHints.add("Ảnh khách " + (i + 1) + " có dấu hiệu mờ (điểm nét "
                        + String.format("%.1f", sharpness) + ", ngưỡng " + sharpnessService.getThreshold() + ")");
            }
            customerBase64.add(java.util.Base64.getEncoder().encodeToString(jpeg));
        }

        // ---- Buoc 3: nap anh mau + anh goc, tao ho so DANG XU LY roi chay AI o nen ----
        // Tra ho so ve ngay o trang thai PROCESSING de nguoi dung co the thoat ra
        // lam viec khac; Gemini chay o luong nen, xong thi cap nhat ho so va giao
        // dien hien chuong thong bao.
        assessment.setClaimPhotoPaths(claimPhotoPaths);
        List<GeminiService.ReferencePayload> references = referenceService.loadPayloads();
        List<String> baselineBase64 = new ArrayList<>();
        for (String path : vehicle.getBaselinePhotoPaths()) {
            try {
                baselineBase64.add(imageService.fileToBase64(Paths.get(path)));
            } catch (Exception e) {
                log.warn("Khong doc duoc anh goc {}: {}", path, e.getMessage());
            }
        }
        assessment.setValidationStatus("PROCESSING");
        assessment.setAssessmentSummary("AI đang thẩm định thiệt hại…");
        assessment.setDamages(List.of());
        assessment.setTotalCompensationVnd(0);
        assessment.setDeductibleVnd(0);
        assessment.setNetCompensationVnd(0);
        ClaimAssessment processing = repository.save(assessment);
        final CustomerVehicle vehicleRef = vehicle;
        final List<String> baselineRef = baselineBase64;
        final List<String> customerRef = customerBase64;
        final List<String> hintsRef = blurryHints;
        final List<String> viewpointsRef = photoViewpoints == null ? List.of() : List.of(photoViewpoints);
        assessExecutor.submit(() -> runAssessmentAsync(processing, vehicleRef, references, baselineRef, customerRef, hintsRef, viewpointsRef));
        return processing;
    }

    /** Chay Gemini + ghi ket qua o nen (ho so da luu o trang thai PROCESSING). */
    private void runAssessmentAsync(ClaimAssessment assessment, CustomerVehicle vehicle,
                                    List<GeminiService.ReferencePayload> references,
                                    List<String> baselineBase64, List<String> customerBase64,
                                    List<String> blurryHints, List<String> photoViewpoints) {
        try {
            GeminiAssessmentResult result = geminiService.assess(
                    vehicle, references, baselineBase64, customerBase64, blurryHints,
                    photoViewpoints, assessment.getCustomerNote());
            finishAssessment(assessment, vehicle, result);
        } catch (Exception e) {
            log.warn("AI loi khi tham dinh ho so {}: {}", assessment.getClaimId(), e.getMessage());
            assessment.setValidationStatus("NEEDS_MORE_INFO");
            assessment.setValidationIssues(List.of("AI gặp lỗi khi thẩm định: " + e.getMessage() + ". Hãy gửi lại hồ sơ."));
            assessment.setAssessmentSummary("AI gặp lỗi khi thẩm định hồ sơ này. Hãy kiểm tra API key / kết nối rồi gửi lại.");
            assessment.setRequiresHumanReview(true);
            assessment.setHumanReviewReason("AI gặp lỗi khi thẩm định — cần gửi lại hồ sơ.");
            ClaimAssessment saved = repository.save(assessment);
            logCondition(saved, "ASSESSMENT");
        }
    }

    /**
     * % khau hao phu tung thay moi theo tuoi xe — bang cua Bao Viet (Quy tac bao hiem
     * vat chat o to, QD 6556/QD-BHBV Dieu 11.1b): duoi 3 nam 0%, 3 den duoi 6 nam
     * 15%, 6 den duoi 10 nam 25%, 10 den duoi 15 nam 35%, tu 15 nam 50%. Chi ap
     * cho phu tung THAY MOI; kinh chan gio va guong chieu hau khong khau hao (theo
     * DBV/PVI). Cong + son khong khau hao.
     */
    static int depreciationPercentForAge(int ageYears) {
        if (ageYears < 3) return 0;
        if (ageYears < 6) return 15;
        if (ageYears < 10) return 25;
        if (ageYears < 15) return 35;
        return 50;
    }

    /** Ghi ket qua AI vao ho so (chay o nen): trang thai, cac vet, tong tien, doi chieu lan truoc. */
    private void finishAssessment(ClaimAssessment assessment, CustomerVehicle vehicle, GeminiAssessmentResult result) {
        String plate = assessment.getLicensePlate();

        // ---- Buoc 4: ghi ket qua ----
        String status = result.getValidation() != null && result.getValidation().getStatus() != null
                ? result.getValidation().getStatus() : "OK";
        assessment.setValidationStatus(status);
        assessment.setValidationIssues(result.getValidation() != null && result.getValidation().getIssues() != null
                ? result.getValidation().getIssues() : List.of());
        assessment.setMissingPhotos(result.getValidation() != null && result.getValidation().getMissingPhotos() != null
                ? result.getValidation().getMissingPhotos() : List.of());
        assessment.setAssessmentSummary(result.getAssessmentSummary());
        assessment.setRequiresHumanReview(result.isRequiresHumanReview());
        assessment.setHumanReviewReason(result.getHumanReviewReason());
        assessment.setConsensusNote(result.getConsensusNote());

        List<ClaimAssessment.DamageItem> damages = new ArrayList<>();
        long total = 0;
        if ("OK".equals(status) && result.getDamages() != null) {
            for (GeminiAssessmentResult.Damage d : result.getDamages()) {
                ClaimAssessment.DamageItem item = new ClaimAssessment.DamageItem();
                item.setPartName(d.getPartName());
                item.setObservedCondition(d.getObservedCondition());
                item.setMatchedReferenceId(d.getMatchedReferenceId());
                item.setReferenceComparisonNote(d.getReferenceComparisonNote());
                item.setSeverityLevel(d.getSeverityLevel());
                item.setDamagePercent(d.getDamagePercent());
                item.setRunsSeen(d.getRunsSeen());
                List<ClaimAssessment.ComponentItem> comps = new ArrayList<>();
                if (d.getComponents() != null) {
                    for (GeminiAssessmentResult.Component c : d.getComponents()) {
                        ClaimAssessment.ComponentItem ci = new ClaimAssessment.ComponentItem();
                        ci.setName(c.getName());
                        ci.setAction(c.getAction());
                        ci.setPartCostVnd(Math.max(0, c.getPartCostVnd()));
                        ci.setLaborCostVnd(Math.max(0, c.getLaborCostVnd()));
                        ci.setPaintCostVnd(Math.max(0, c.getPaintCostVnd()));
                        ci.setNote(c.getNote());
                        comps.add(ci);
                    }
                }
                item.setComponents(comps);
                item.setIndirectNote(d.getIndirectNote());
                item.setRepairDays(Math.max(0, d.getRepairDays()));
                item.setEstimatedCostVnd(d.getEstimatedCostVnd());
                item.setConfidenceScore(d.getConfidenceScore());
                damages.add(item);
                total += d.getEstimatedCostVnd();
            }
        }
        assessment.setDamages(damages);
        // ---- Khau hao theo doi xe: chi tru vao vet thay moi (Muc 10 = 100%), tru kinh/guong ----
        // Gia goc van theo bo phan x muc do (khong theo hang xe); xe cang cu thi phu tung
        // thay moi cang bi tru khau hao, dung thuc te bao hiem than vo.
        long totalBeforeDep = total;
        int vehicleYear = vehicle != null ? vehicle.getYear() : 0;
        assessment.setVehicleYear(vehicleYear);
        int depPct = 0;
        if ("OK".equals(status) && vehicleYear > 0) {
            int age = java.time.Year.now().getValue() - vehicleYear;
            depPct = depreciationPercentForAge(age);
            if (depPct > 0) {
                for (ClaimAssessment.DamageItem item : damages) {
                    String canon = priceTableService.canonicalPart(item.getPartName());
                    if ("Kính chắn gió".equals(canon) || "Gương chiếu hậu".equals(canon)) continue;
                    long before = item.getEstimatedCostVnd();
                    if (item.getComponents() != null && !item.getComponents().isEmpty()) {
                        // Khau hao theo CHI TIET: chi tru tien phu tung cua chi tiet THAY moi
                        // (cong + son khong tru), roi cong lai tong vet tu cac chi tiet.
                        long compSum = 0;
                        for (ClaimAssessment.ComponentItem ci : item.getComponents()) {
                            if ("THAY".equalsIgnoreCase(ci.getAction() == null ? "" : ci.getAction().trim())
                                    && ci.getPartCostVnd() > 0) {
                                ci.setPartCostVnd(Math.round(ci.getPartCostVnd() * (100 - depPct) / 100000.0) * 1000);
                            }
                            compSum += ci.getPartCostVnd() + ci.getLaborCostVnd() + ci.getPaintCostVnd();
                        }
                        if (compSum > 0) item.setEstimatedCostVnd(compSum);
                    } else if (item.getSeverityLevel() == 10) {
                        // Ho so khong co chi tiet: giu cach cu (tru ca vet Muc 10 = thay moi hoan toan).
                        long after = Math.round(before * (100 - depPct) / 100000.0) * 1000;
                        item.setEstimatedCostVnd(after);
                        if (item.getPriceMinVnd() > 0) item.setPriceMinVnd(Math.round(item.getPriceMinVnd() * (100 - depPct) / 100000.0) * 1000);
                        if (item.getPriceMaxVnd() > 0) item.setPriceMaxVnd(Math.round(item.getPriceMaxVnd() * (100 - depPct) / 100000.0) * 1000);
                    }
                    total += item.getEstimatedCostVnd() - before;
                }
                String note = "Đã trừ khấu hao theo đời xe: xe năm " + vehicleYear + " khấu hao " + depPct
                        + "% cho phụ tùng thay mới = trừ " + String.format("%,d", Math.max(0, totalBeforeDep - total))
                        + " đ (theo bảng Bảo Việt 0/15/25/35/50%; trừ kính chắn gió/gương chiếu hậu; công và sơn không khấu hao).";
                String cn = assessment.getConsensusNote();
                assessment.setConsensusNote(cn == null || cn.isBlank() ? note : cn + " " + note);
            }
        }
        assessment.setDepreciationPercent(depPct);
        assessment.setDepreciationAmountVnd(Math.max(0, totalBeforeDep - total));
        boolean luxury = VehicleSegment.isLuxury(vehicle);
        // U4 (10/12/2026): dien cach sua + dao dong SAU khi tru khau hao, tu
        // dung nguon gia cua vet (chi tiet / bang theo xe / bang chung) — goi
        // truoc khau hao se lay sai khoang vi gia vet doi sau do.
        String modelKey = priceTableService.modelKeyFor(vehicle);
        for (ClaimAssessment.DamageItem item : damages) {
            fillRepairInfo(item, luxury, modelKey);
        }
        assessment.setVehicleSegment(VehicleSegment.label(luxury));
        if ("OK".equals(status)) {
            String segNote = luxury
                    ? "Phân khúc xe: XE SANG — đã áp bảng giá xe sang (giá gara ngoài); chi tiết chưa có giá xe sang thật đang dùng tạm giá phổ thông và được gắn cờ cần báo giá hãng."
                    : "Phân khúc xe: xe phổ thông — áp bảng giá phổ thông.";
            String cn2 = assessment.getConsensusNote();
            assessment.setConsensusNote(cn2 == null || cn2.isBlank() ? segNote : cn2 + " " + segNote);
        }
        // Tong tien = tong cac vet sau khi gop trung lap (tin tong tu Gemini chi khi khop).
        // Tru muc mien thuong (mac dinh 500.000d/vu, tham chieu MoMo): so thuc nhan = max(0, tong - mien thuong).
        long deductible = "OK".equals(status) ? appConfigService.getDeductibleVnd() : 0;
        assessment.setTotalCompensationVnd("OK".equals(status) ? total : 0);
        assessment.setDeductibleVnd(deductible);
        assessment.setNetCompensationVnd("OK".equals(status) ? Math.max(0, total - deductible) : 0);

        // ---- Buoc 5: doi chieu voi lan tham dinh truoc cua cung xe ----
        // Cung 1 xe ma tong lech qua 1 trieu so voi lan truoc -> gan co de giam dinh vien
        // doi chieu (tranh truong hop chay lai cung bo anh ma ra so khac xa).
        // KHOA GIA (08/12/2026): tong moi TU DONG ap dung (khong chan duyet), kem bang
        // doi chieu tung vet (them/bot/doi muc do, doi nac, doi tien) + nut "Giu so cu".
        if ("OK".equals(status)) {
            try {
                for (ClaimAssessment prev : repository.findByLicensePlateOrderByCreatedAtDesc(plate)) {
                    if (!"OK".equals(prev.getValidationStatus())) continue;
                    assessment.setPreviousTotalVnd(prev.getTotalCompensationVnd());
                    assessment.setKeepPreviousTotal(false);
                    List<ChangeEntry> changes = buildChangesFromPrevious(prev, assessment.getDamages());
                    assessment.setChangesFromPrevious(toChangesJson(changes));
                    long diff = Math.abs(total - prev.getTotalCompensationVnd());
                    if (diff > 1_000_000) {
                        assessment.setRequiresHumanReview(true);
                        String prevDate = prev.getCreatedAt() == null ? "không rõ ngày"
                                : String.valueOf(prev.getCreatedAt()).substring(0, 10);
                        String flag = "Tổng chênh " + String.format("%,d", diff)
                                + " đ so với lần thẩm định trước (mã " + prev.getClaimId()
                                + ", ngày " + prevDate + ") — cần giám định viên đối chiếu.";
                        String reason = assessment.getHumanReviewReason();
                        assessment.setHumanReviewReason(reason == null || reason.isBlank() ? flag : reason + " " + flag);
                    }
                    if (diff > 5_000_000) {
                        // KIEM CHUNG NGHIEM NGAT (09/12/2026): tong lech qua 5tr so voi
                        // lan truoc -> danh dau can kiem tra + dinh kem bang chung AI
                        // (so lan chay thay tung vet + muc do da bo phieu) trong bang
                        // thay doi ben duoi. KHONG phai cua chan duyet: tong moi van
                        // TU DONG ap dung, giam dinh vien chi can xem lai + bam
                        // "Giu so cu" neu muon quay lai tong cu.
                        assessment.setRequiresHumanReview(true);
                        String warn = "Tổng đổi " + String.format("%,d", diff)
                                + " đ so với lần trước — đã tự áp dụng tổng mới, xem vết đổi bên dưới; bấm 'Giữ số cũ' nếu muốn quay lại tổng cũ.";
                        String strict = "Tổng chênh " + String.format("%,d", diff)
                                + " đ so với lần thẩm định trước — vượt ngưỡng 5.000.000 đ: cần giám định viên kiểm tra kỹ; bằng chứng AI (số lần chạy thấy từng vết + mức độ đã bỏ phiếu) đã đính kèm trong bảng thay đổi bên dưới.";
                        String reason = assessment.getHumanReviewReason();
                        String combined = reason == null || reason.isBlank() ? warn : reason + " " + warn;
                        assessment.setHumanReviewReason(combined + " " + strict);
                    }
                    if (!changes.isEmpty()) {
                        List<String> changeTexts = new ArrayList<>();
                        for (ChangeEntry c : changes) changeTexts.add(c.describe());
                        String cn = assessment.getConsensusNote();
                        String changeText = "Thay đổi so với lần trước (" + prev.getClaimId() + "): "
                                + String.join("; ", changeTexts) + ".";
                        assessment.setConsensusNote(cn == null || cn.isBlank() ? changeText : cn + " " + changeText);
                    }
                    break;
                }
            } catch (Exception e) {
                log.warn("Khong doi chieu duoc voi lan tham dinh truoc: {}", e.getMessage());
            }
        }
        // ---- Buoc 6: kiem tra cheo ket qua AI theo quy tac cung cua bang gia ----
        // AI quyet nguoc quy tac (chi tiet chi-thay ma de xuat SUA, chi tiet khong
        // co trong bang ma co tinh tien, chi tiet 0d trong bang ma tinh tien) thi
        // GAN CO giam dinh vien — khong tu sua tien cua AI.
        if ("OK".equals(status) && assessment.getDamages() != null) {
            try {
                List<String> ruleFlags = new ArrayList<>();
                boolean luxurySeg = VehicleSegment.isLuxuryLabel(assessment.getVehicleSegment());
                List<String> luxFallback = new ArrayList<>();
                for (ClaimAssessment.DamageItem item : assessment.getDamages()) {
                    String canon = priceTableService.canonicalPart(item.getPartName());
                    if (item.getComponents() != null) {
                        for (ClaimAssessment.ComponentItem c : item.getComponents()) {
                            long compTotal = c.getPartCostVnd() + c.getLaborCostVnd() + c.getPaintCostVnd();
                            ComponentTableService.ComponentRow row =
                                    componentTableService.findComponent(canon, c.getName(), luxurySeg);
                            if (luxurySeg && compTotal > 0 && row != null
                                    && !componentTableService.hasLuxuryPrice(canon, c.getName())
                                    && !luxFallback.contains(c.getName())) {
                                luxFallback.add(c.getName());
                            }
                            boolean thay = "THAY".equalsIgnoreCase(c.getAction() == null ? "" : c.getAction().trim());
                            if (row == null) {
                                if (compTotal > 0) {
                                    ruleFlags.add("Chi tiết '" + c.getName() + "' (vết " + item.getPartName()
                                            + ") không có trong bảng giá chi tiết nhưng đang tính tiền — cần đối chiếu.");
                                }
                            } else if (!row.repairable() && !thay) {
                                ruleFlags.add("Chi tiết '" + c.getName() + "' (vết " + item.getPartName()
                                        + ") thuộc nhóm chỉ thay mới nhưng AI đề xuất sửa — cần xác nhận.");
                            } else if (row.partMax() == 0 && row.laborMax() == 0 && row.paintMax() == 0 && compTotal > 0) {
                                ruleFlags.add("Chi tiết '" + c.getName() + "' (vết " + item.getPartName()
                                        + ") chưa có giá công khai trong bảng (0đ) nhưng đang tính tiền — cần báo giá hãng.");
                            }
                        }
                    }
                    if ((item.getComponents() == null || item.getComponents().isEmpty())
                            && item.getEstimatedCostVnd() > 0
                            && priceTableService.anchorsFor(item.getPartName(), item.getSeverityLevel(), luxurySeg) == null) {
                        ruleFlags.add("Vết '" + item.getPartName() + "' không có trong bảng giá bộ phận và không có chi tiết cấu thành — cần đối chiếu giá.");
                    }
                }
                if (!luxFallback.isEmpty()) {
                    ruleFlags.add("Xe sang: các chi tiết " + String.join(", ", luxFallback)
                            + " chưa có giá xe sang thật trong bảng (đang dùng tạm giá phổ thông) — cần báo giá hãng trước khi chốt tiền.");
                }
                if (!ruleFlags.isEmpty()) {
                    assessment.setRequiresHumanReview(true);
                    String flag = "Kiểm tra chéo theo bảng giá phát hiện " + ruleFlags.size() + " điểm cần xem lại: "
                            + String.join(" ", ruleFlags);
                    String reason = assessment.getHumanReviewReason();
                    assessment.setHumanReviewReason(reason == null || reason.isBlank() ? flag : reason + " " + flag);
                }
            } catch (Exception e) {
                log.warn("Khong kiem tra cheo duoc ket qua AI theo bang gia: {}", e.getMessage());
            }
        }
        ClaimAssessment saved = repository.save(assessment);
        // Ghi moc tinh trang sau tham dinh vao lich su tinh trang xe.
        logCondition(saved, "ASSESSMENT");
    }

    /**
     * Giam dinh vien chinh sua thu cong cac vet/gia sau khi AI ra bao cao, truoc
     * khi in form danh gia: thay danh sach vet, tinh lai tong + so thuc nhan
     * (giu nguyen muc mien thuong cua ho so), danh dau da sua tay va ghi 1 moc
     * vao lich su tinh trang xe.
     */
    public ClaimAssessment updateDamages(String key, List<ClaimAssessment.DamageItem> damages) {
        ClaimAssessment a = getClaim(key);
        if (!"OK".equals(a.getValidationStatus())) {
            throw new IllegalArgumentException("Chỉ chỉnh sửa được hồ sơ đã thẩm định xong (trạng thái OK).");
        }
        // Giu lai chi tiet cau thanh cua vet cu neu form sua khong gui kem (sua o cap vet).
        Map<String, ClaimAssessment.DamageItem> oldByPart = new HashMap<>();
        if (a.getDamages() != null) {
            for (ClaimAssessment.DamageItem old : a.getDamages()) {
                if (old.getPartName() != null) oldByPart.put(old.getPartName(), old);
            }
        }
        List<ClaimAssessment.DamageItem> cleaned = new ArrayList<>();
        long total = 0;
        // U4: lay key dong xe cua ho so goc de dao dong lay tu bang theo xe.
        String updModelKey = null;
        try {
            updModelKey = vehicleService.findById(a.getVehicleId())
                    .map(priceTableService::modelKeyFor).orElse(null);
        } catch (Exception ignored) {
            // khong lay duoc xe goc: dao dong roi ve bang gia chung
        }
        if (damages != null) {
            for (ClaimAssessment.DamageItem d : damages) {
                if (d == null || d.getPartName() == null || d.getPartName().isBlank()) continue;
                if ((d.getComponents() == null || d.getComponents().isEmpty()) && oldByPart.containsKey(d.getPartName())) {
                    ClaimAssessment.DamageItem old = oldByPart.get(d.getPartName());
                    d.setComponents(old.getComponents());
                    if (d.getIndirectNote() == null) d.setIndirectNote(old.getIndirectNote());
                    if (d.getRepairDays() <= 0) d.setRepairDays(old.getRepairDays());
                    if (d.getRunsSeen() <= 0) d.setRunsSeen(old.getRunsSeen());
                }
                if (d.getEstimatedCostVnd() < 0) d.setEstimatedCostVnd(0);
                if (d.getDamagePercent() < 0) d.setDamagePercent(0);
                if (d.getDamagePercent() > 100) d.setDamagePercent(100);
                fillRepairInfo(d, VehicleSegment.isLuxuryLabel(a.getVehicleSegment()), updModelKey);
                cleaned.add(d);
                total += d.getEstimatedCostVnd();
            }
        }
        a.setDamages(cleaned);
        a.setTotalCompensationVnd(total);
        a.setNetCompensationVnd(Math.max(0, total - a.getDeductibleVnd()));
        a.setManuallyEdited(true);
        ClaimAssessment saved = repository.save(a);
        logCondition(saved, "MANUAL_EDIT");
        return saved;
    }

    /**
     * Giam dinh vien bam "Giu so cu": giu tong cua lan tham dinh truoc lam so
     * hien thi (tong moi van luu trong ho so, chi doi co hien thi). Chi dung khi
     * ho so co tong truoc (previousTotalVnd > 0). Ghi 1 moc vao lich su xe.
     */
    public ClaimAssessment keepPreviousTotal(String key) {
        ClaimAssessment a = getClaim(key);
        if (!"OK".equals(a.getValidationStatus())) {
            throw new IllegalArgumentException("Chỉ giữ số cũ được với hồ sơ đã thẩm định xong (trạng thái OK).");
        }
        if (a.getPreviousTotalVnd() <= 0) {
            throw new IllegalArgumentException("Hồ sơ này không có tổng lần trước để giữ lại.");
        }
        a.setKeepPreviousTotal(true);
        ClaimAssessment saved = repository.save(a);
        logCondition(saved, "KEEP_PREVIOUS_TOTAL");
        return saved;
    }

    /**
     * Giam dinh vien bam "Dung tong moi" (hoan tac "Giu so cu"): quay lai hien
     * thi tong moi cua lan tham dinh nay.
     */
    public ClaimAssessment useNewTotal(String key) {
        ClaimAssessment a = getClaim(key);
        if (!"OK".equals(a.getValidationStatus())) {
            throw new IllegalArgumentException("Chỉ dùng tổng mới được với hồ sơ đã thẩm định xong (trạng thái OK).");
        }
        if (a.getPreviousTotalVnd() <= 0) {
            throw new IllegalArgumentException("Hồ sơ này không có tổng lần trước.");
        }
        a.setKeepPreviousTotal(false);
        ClaimAssessment saved = repository.save(a);
        logCondition(saved, "USE_NEW_TOTAL");
        return saved;
    }

    /** 1 muc thay doi cua 1 vet so voi lan tham dinh truoc (de ghi JSON + hien thi). */
    private static final class ChangeEntry {
        final String partName;
        final String change; // ADDED | REMOVED | CHANGED
        final int oldSeverity;
        final int newSeverity;
        final int oldTier; // nac suy ra tu tien, -1 = khong co gia
        final int newTier;
        final long oldMoney;
        final long newMoney;
        final int oldRunsSeen; // so lan chay thay vet nay lan truoc (0 = ho so cu/chua co)
        final int newRunsSeen; // so lan chay thay vet nay lan nay (0 = chua co)

        ChangeEntry(String partName, String change, int oldSeverity, int newSeverity,
                    int oldTier, int newTier, long oldMoney, long newMoney,
                    int oldRunsSeen, int newRunsSeen) {
            this.partName = partName;
            this.change = change;
            this.oldSeverity = oldSeverity;
            this.newSeverity = newSeverity;
            this.oldTier = oldTier;
            this.newTier = newTier;
            this.oldMoney = oldMoney;
            this.newMoney = newMoney;
            this.oldRunsSeen = oldRunsSeen;
            this.newRunsSeen = newRunsSeen;
        }

        String describe() {
            String tier = oldTier < 0 ? "—" : String.valueOf(oldTier);
            String tier2 = newTier < 0 ? "—" : String.valueOf(newTier);
            String ev = newRunsSeen > 0 ? " — AI thấy " + newRunsSeen + "/9 lần" : "";
            String evOld = oldRunsSeen > 0 ? " — lần trước AI thấy " + oldRunsSeen + "/9 lần" : "";
            if ("ADDED".equals(change)) {
                return partName + ": vết mới (Mức " + newSeverity + ", nấc " + tier2 + ", "
                        + String.format("%,d", newMoney) + " đ)" + ev;
            }
            if ("REMOVED".equals(change)) {
                return partName + ": đã bỏ (Mức " + oldSeverity + ", "
                        + String.format("%,d", oldMoney) + " đ)" + evOld;
            }
            return partName + ": Mức " + oldSeverity + " -> Mức " + newSeverity
                    + ", nấc " + tier + " -> " + tier2
                    + ", " + String.format("%,d", oldMoney) + " đ -> " + String.format("%,d", newMoney) + " đ" + ev;
        }

        String toJson() {
            return "{\"partName\":" + jsonString(partName)
                    + ",\"change\":\"" + change + "\""
                    + ",\"oldSeverity\":" + oldSeverity
                    + ",\"newSeverity\":" + newSeverity
                    + ",\"oldTier\":" + oldTier
                    + ",\"newTier\":" + newTier
                    + ",\"oldMoney\":" + oldMoney
                    + ",\"newMoney\":" + newMoney
                    + ",\"oldRunsSeen\":" + oldRunsSeen
                    + ",\"newRunsSeen\":" + newRunsSeen + "}";
        }
    }

    /** So sanh tung vet voi lan tham dinh truoc — U1 (10/12/2026): ghep theo
     *  KHOA NHOM (bo phan chuan + ben), khong ghep theo ten tho AI goi. Ten
     *  doi kieu ("Den pha (phai)" -> "Den pha phai") van la 1 vet, khong con
     *  hien "vet moi + vet bo" nua. Ten hien thi lay ten moi (ten chuan). */
    private List<ChangeEntry> buildChangesFromPrevious(ClaimAssessment prev, List<ClaimAssessment.DamageItem> damages) {
        List<ChangeEntry> out = new ArrayList<>();
        Map<String, ClaimAssessment.DamageItem> prevByPart = new LinkedHashMap<>();
        if (prev.getDamages() != null) {
            for (ClaimAssessment.DamageItem d : prev.getDamages()) {
                if (d != null && d.getPartName() != null) prevByPart.putIfAbsent(priceTableService.groupKey(d.getPartName()), d);
            }
        }
        Set<String> seen = new HashSet<>();
        if (damages != null) {
            for (ClaimAssessment.DamageItem d : damages) {
                if (d == null || d.getPartName() == null) continue;
                seen.add(priceTableService.groupKey(d.getPartName()));
                ClaimAssessment.DamageItem old = prevByPart.get(priceTableService.groupKey(d.getPartName()));
                if (old == null) {
                    out.add(new ChangeEntry(d.getPartName(), "ADDED", 0, d.getSeverityLevel(),
                            -1, tierOf(d), 0, d.getEstimatedCostVnd(), 0, d.getRunsSeen()));
                } else if (old.getSeverityLevel() != d.getSeverityLevel()
                        || tierOf(old) != tierOf(d)
                        || old.getEstimatedCostVnd() != d.getEstimatedCostVnd()) {
                    out.add(new ChangeEntry(d.getPartName(), "CHANGED", old.getSeverityLevel(), d.getSeverityLevel(),
                            tierOf(old), tierOf(d), old.getEstimatedCostVnd(), d.getEstimatedCostVnd(),
                            old.getRunsSeen(), d.getRunsSeen()));
                }
            }
        }
        if (prev.getDamages() != null) {
            for (ClaimAssessment.DamageItem d : prev.getDamages()) {
                if (d != null && d.getPartName() != null && !seen.contains(priceTableService.groupKey(d.getPartName()))) {
                    out.add(new ChangeEntry(d.getPartName(), "REMOVED", d.getSeverityLevel(), 0,
                            tierOf(d), -1, d.getEstimatedCostVnd(), 0, d.getRunsSeen(), 0));
                }
            }
        }
        return out;
    }

    /** Nac suy ra tu tien cua vet so voi [priceMin, priceMax] (0=min, 1=giua, 2=max; -1 = khong co gia). Chi de hien thi doi chieu, khong phai nac AI chon. */
    private static int tierOf(ClaimAssessment.DamageItem d) {
        if (d.getPriceMinVnd() <= 0 || d.getPriceMaxVnd() <= 0) return -1;
        if (d.getEstimatedCostVnd() <= d.getPriceMinVnd()) return 0;
        if (d.getEstimatedCostVnd() >= d.getPriceMaxVnd()) return 2;
        return 1;
    }

    /** Ghep danh sach thay doi thanh JSON text (khong dung ObjectMapper — service nay khong co san). */
    private static String toChangesJson(List<ChangeEntry> changes) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < changes.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(changes.get(i).toJson());
        }
        return sb.append("]").toString();
    }

    /** Escape chuoi cho JSON thu cong (chi can cho ten bo phan). */
    private static String jsonString(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** Ghi 1 moc vao lich su tinh trang xe (loi ghi log chi canh bao, khong lam hong luong chinh). */
    private void logCondition(ClaimAssessment a, String source) {
        try {
            VehicleConditionLog entry = new VehicleConditionLog();
            entry.setVehicleId(a.getVehicleId());
            entry.setLicensePlate(a.getLicensePlate());
            entry.setSource(source);
            entry.setClaimId(a.getClaimId());
            List<String> details = new ArrayList<>();
            if ("KEEP_PREVIOUS_TOTAL".equals(source)) {
                entry.setSummary("Giám định viên giữ tổng cũ cho hồ sơ " + a.getClaimId() + ": tổng mới "
                        + String.format("%,d", a.getTotalCompensationVnd()) + " đ, giữ lại tổng cũ "
                        + String.format("%,d", a.getPreviousTotalVnd()) + " đ.");
            } else if ("USE_NEW_TOTAL".equals(source)) {
                entry.setSummary("Giám định viên dùng lại tổng mới cho hồ sơ " + a.getClaimId() + ": "
                        + String.format("%,d", a.getTotalCompensationVnd()) + " đ (tổng cũ "
                        + String.format("%,d", a.getPreviousTotalVnd()) + " đ).");
            } else if ("MANUAL_EDIT".equals(source)) {
                entry.setSummary("Giám định viên chỉnh sửa thủ công hồ sơ " + a.getClaimId() + ": "
                        + a.getDamages().size() + " vết, tổng thiệt hại "
                        + String.format("%,d", a.getTotalCompensationVnd()) + " đ, bồi thường thực nhận "
                        + String.format("%,d", a.getNetCompensationVnd()) + " đ.");
            } else if ("OK".equals(a.getValidationStatus())) {
                entry.setSummary("Thẩm định " + a.getClaimId() + ": " + a.getDamages().size()
                        + " vết hư hại, tổng thiệt hại " + String.format("%,d", a.getTotalCompensationVnd())
                        + " đ, bồi thường thực nhận " + String.format("%,d", a.getNetCompensationVnd()) + " đ.");
            } else if ("NEEDS_MORE_INFO".equals(a.getValidationStatus())) {
                entry.setSummary("Thẩm định " + a.getClaimId() + ": chưa đủ điều kiện, cần bổ sung ảnh/thông tin.");
            } else {
                entry.setSummary("Thẩm định " + a.getClaimId() + ": bị từ chối ở bước kiểm tra ảnh.");
            }
            if (a.getDamages() != null) {
                for (ClaimAssessment.DamageItem d : a.getDamages()) {
                    details.add(d.getPartName() + " — Mức " + d.getSeverityLevel()
                            + (d.getDamagePercent() > 0 ? " (hư hại ~" + d.getDamagePercent() + "%)" : "")
                            + (d.getRepairMethod() != null && !d.getRepairMethod().isBlank() ? " — cách sửa: " + d.getRepairMethod() : "")
                            + (d.getComponents() != null && !d.getComponents().isEmpty()
                                    ? " [" + d.getComponents().size() + " chi tiết: "
                                            + String.join(", ", d.getComponents().stream()
                                                    .map(c -> c.getName() + " (" + ("THAY".equalsIgnoreCase(c.getAction() == null ? "" : c.getAction().trim()) ? "thay" : "sửa") + ")")
                                                    .toList()) + "]" : "")
                            + " — " + String.format("%,d", d.getEstimatedCostVnd()) + " đ");
                }
            }
            if (details.isEmpty() && a.getValidationIssues() != null) {
                details.addAll(a.getValidationIssues());
            }
            entry.setDetails(details);
            conditionLogRepository.save(entry);
        } catch (Exception e) {
            log.warn("Khong ghi duoc lich su tinh trang cho ho so {}: {}", a.getClaimId(), e.getMessage());
        }
    }

    private ClaimAssessment saveRejected(ClaimAssessment assessment, String status,
                                         List<String> issues, List<String> missingPhotos) {
        assessment.setValidationStatus(status);
        assessment.setValidationIssues(issues);
        assessment.setMissingPhotos(missingPhotos);
        assessment.setDamages(List.of());
        assessment.setTotalCompensationVnd(0);
        assessment.setDeductibleVnd(0);
        assessment.setNetCompensationVnd(0);
        assessment.setRequiresHumanReview(false);
        assessment.setHumanReviewReason("");
        assessment.setAssessmentSummary(status.equals("REJECTED")
                ? "Hồ sơ bị từ chối ở bước kiểm tra: " + String.join(" ", issues)
                : "Hồ sơ chưa đủ điều kiện thẩm định, cần bổ sung thông tin/ảnh.");
        return repository.save(assessment);
    }

    private String generateClaimId() {
        String date = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        int random = ThreadLocalRandom.current().nextInt(1000, 10000);
        return "CLM-" + date + "-" + random;
    }

    public List<ClaimAssessment> history() {
        return repository.findAll();
    }

    /** Lay 1 ho so day du de xem chi tiet: nhan ca id noi bo (UUID) lan ma ho so (CLM-...). */
    public ClaimAssessment getClaim(String key) {
        return repository.findById(key)
                .or(() -> repository.findByClaimId(key))
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy hồ sơ thẩm định."));
    }

    public List<ClaimAssessment> historyByPlate(String plate) {
        return repository.findByLicensePlateOrderByCreatedAtDesc(VehicleService.normalizePlate(plate));
    }

    /** Xoa 1 ho so tham dinh + thu muc anh thiet hai cua ho so. Ho so dang
     *  PROCESSING (AI chay nen) thi chan — cho xong roi xoa. Lich su tinh
     *  trang xe (condition log) giu nguyen. */
    public String deleteClaim(String key) {
        ClaimAssessment claim = getClaim(key);
        if ("PROCESSING".equals(claim.getValidationStatus())) {
            throw new IllegalArgumentException("Hồ sơ đang được AI xử lý, chờ thẩm định xong rồi xóa.");
        }
        repository.deleteById(claim.getId());
        try {
            Path dir = Paths.get(claimDir, claim.getClaimId());
            if (Files.isDirectory(dir)) {
                try (var stream = Files.walk(dir)) {
                    stream.sorted(java.util.Comparator.reverseOrder())
                            .forEach(p -> {
                                try {
                                    Files.deleteIfExists(p);
                                } catch (IOException ignored) {
                                    // bo qua tung file loi
                                }
                            });
                }
            }
        } catch (Exception e) {
            log.warn("Không xóa được thư mục ảnh của hồ sơ {}: {}", claim.getClaimId(), e.getMessage());
        }
        return claim.getClaimId();
    }
}
