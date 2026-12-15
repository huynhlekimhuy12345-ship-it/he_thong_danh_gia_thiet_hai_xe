package com.aimotor.claim.controller;

import com.aimotor.claim.service.PriceTableService;
import org.springframework.web.bind.annotation.*;

/**
 * Bang bao gia phu tung theo dung dong xe (hang + model da xac nhan tren ho
 * so): man hinh chinh sua bao cao bam "Goi y chinh sua gia" thi hien tai lieu
 * bao gia cua dung dong xe do ngay tren man hinh de giam dinh vien doi chieu
 * khi sua gia tung vet. Gia sua tay hoan toan, khong con goi y gia tu dong.
 */
@RestController
@RequestMapping("/api/prices")
public class PriceController {

    private final PriceTableService priceTableService;

    public PriceController(PriceTableService priceTableService) {
        this.priceTableService = priceTableService;
    }

    /** Bang bao gia phu tung cua dung dong xe (JSON) cho man hinh chinh sua bao cao. */
    @GetMapping("/model-sheet")
    public PriceTableService.ModelPriceSheet modelSheet(
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "model", required = false) String model) {
        return priceTableService.modelPriceSheet(brand, model);
    }
}
