package com.aimotor.claim.controller;

import com.aimotor.claim.service.PriceTableService;
import org.springframework.web.bind.annotation.*;

/**
 * Goi y gia theo bang gia tham chieu (bo phan x muc do) — dung cho man hinh
 * chinh sua bao cao: giam dinh vien doi muc do/bo phan thi gia tu goi y theo
 * bang (3 nac min/giua/max), van sua tay duoc. Tra cuu bang gia o backend nen
 * tra loi ngay, khong can goi AI.
 */
@RestController
@RequestMapping("/api/prices")
public class PriceController {

    private final PriceTableService priceTableService;

    public PriceController(PriceTableService priceTableService) {
        this.priceTableService = priceTableService;
    }

    @GetMapping("/suggest")
    public PriceSuggestion suggest(@RequestParam("partName") String partName,
                                   @RequestParam("severityLevel") int severityLevel,
                                   @RequestParam(value = "segment", required = false) String segment) {
        boolean luxury = com.aimotor.claim.service.VehicleSegment.isLuxuryLabel(segment);
        long[] anchors = priceTableService.anchorsFor(partName, severityLevel, luxury);
        if (anchors == null) {
            return new PriceSuggestion(false, partName, severityLevel, null, null, null, null);
        }
        String canon = priceTableService.canonicalPart(partName);
        return new PriceSuggestion(true, canon != null ? canon : partName, severityLevel,
                anchors[0], anchors[1], anchors[2],
                priceTableService.actionFor(partName, severityLevel, luxury));
    }

    /** Gia goi y theo bang: 3 nac min / giua / max + cach sua de xuat cua (bo phan x muc do). */
    public record PriceSuggestion(boolean found, String part, int severityLevel,
                                  Long minVnd, Long midVnd, Long maxVnd, String action) {
    }
}
