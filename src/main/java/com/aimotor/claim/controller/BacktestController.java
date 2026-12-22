package com.aimotor.claim.controller;

import com.aimotor.claim.dto.GeminiAssessmentResult;
import com.aimotor.claim.model.CustomerVehicle;
import com.aimotor.claim.service.GeminiService;
import com.aimotor.claim.service.ImagePreprocessingService;
import com.aimotor.claim.service.ReferenceLibraryService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;

/**
 * BACK-TEST (chi de do do chinh xac, KHONG phai luong nghiep vu):
 * chay 1 vu that da biet tien that qua AI de so tong AI voi tien that.
 * Khong kiem tra danh tinh, khong luu ho so vao DB. Anh mau cua chinh vu
 * dang test bi LOAI khoi kho mau gui cho AI (tranh AI "nhin bai" cua minh).
 */
@RestController
@RequestMapping("/api/backtest")
public class BacktestController {

    private final GeminiService geminiService;
    private final ReferenceLibraryService referenceService;
    private final ImagePreprocessingService imageService;

    public BacktestController(GeminiService geminiService,
                              ReferenceLibraryService referenceService,
                              ImagePreprocessingService imageService) {
        this.geminiService = geminiService;
        this.referenceService = referenceService;
        this.imageService = imageService;
    }

    @PostMapping(value = "/assess", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BacktestResult assess(
            @RequestParam("vehicleType") String vehicleType,
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "model", required = false) String model,
            @RequestParam(value = "year", required = false, defaultValue = "0") int year,
            @RequestParam(value = "color", required = false) String color,
            @RequestParam(value = "excludeRefPrefix", required = false) String excludeRefPrefix,
            @RequestParam("photos") MultipartFile[] photos) throws Exception {
        CustomerVehicle vehicle = new CustomerVehicle();
        vehicle.setOwnerName("BACK-TEST");
        vehicle.setLicensePlate("BACKTEST");
        vehicle.setCustomerPhone("0900000000");
        vehicle.setVehicleType(vehicleType);
        vehicle.setBrand(brand);
        vehicle.setModel(model);
        vehicle.setYear(year);
        vehicle.setColor(color == null || color.isBlank() ? "Không rõ" : color);

        List<GeminiService.ReferencePayload> references = new ArrayList<>();
        for (GeminiService.ReferencePayload p : referenceService.loadPayloads()) {
            String refId = p.reference().getReferenceId();
            if (excludeRefPrefix != null && !excludeRefPrefix.isBlank()
                    && refId != null && refId.startsWith(excludeRefPrefix)) {
                continue;
            }
            references.add(p);
        }
        List<String> customerBase64 = new ArrayList<>();
        for (MultipartFile photo : photos) {
            if (photo != null && !photo.isEmpty()) {
                imageService.validateImage(photo);
                customerBase64.add(imageService.toBase64(photo));
            }
        }
        GeminiAssessmentResult result = geminiService.assess(
                vehicle, references, List.of(), customerBase64, List.of(), List.of(),
                "BACK-TEST: ảnh vụ thật đã biết kết quả, dùng để đo độ chính xác của AI.");
        List<DamageLine> lines = new ArrayList<>();
        if (result.getDamages() != null) {
            for (GeminiAssessmentResult.Damage d : result.getDamages()) {
                lines.add(new DamageLine(d.getPartName(), d.getSeverityLevel(),
                        d.getDamagePercent(), d.getEstimatedCostVnd()));
            }
        }
        return new BacktestResult(
                result.getValidation() == null ? null : result.getValidation().getStatus(),
                result.getTotalCompensationVnd(),
                result.getConsensusNote(),
                result.isRequiresHumanReview(),
                lines);
    }

    public record DamageLine(String partName, int severityLevel, int damagePercent, long estimatedCostVnd) {
    }

    public record BacktestResult(String validationStatus, long totalCompensationVnd,
                                 String consensusNote, boolean requiresHumanReview,
                                 List<DamageLine> damages) {
    }
}
