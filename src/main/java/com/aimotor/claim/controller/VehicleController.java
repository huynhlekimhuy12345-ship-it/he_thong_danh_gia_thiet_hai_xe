package com.aimotor.claim.controller;

import com.aimotor.claim.model.CustomerVehicle;
import com.aimotor.claim.model.PendingRegistration;
import com.aimotor.claim.service.VehicleService;
import com.aimotor.claim.service.VerificationAuditService;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** API Ho so xe goc (mua bao hiem / dang ky xe + anh goc luc mua bao hiem). */
@RestController
@RequestMapping("/api/vehicles")
public class VehicleController {

    private final VehicleService service;
    private final VerificationAuditService auditService;

    public VehicleController(VehicleService service, VerificationAuditService auditService) {
        this.service = service;
        this.auditService = auditService;
    }

    @GetMapping
    public List<CustomerVehicle> list() {
        return service.listAll().stream().map(VehicleService::maskedCopy).toList();
    }

    @GetMapping("/{plate}")
    public ResponseEntity<?> get(@PathVariable String plate) {
        return service.findByPlate(plate)
                .<ResponseEntity<?>>map(v -> ResponseEntity.ok(VehicleService.maskedCopy(v)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "Không tìm thấy xe biển số " + plate)));
    }

    /**
     * Lich su tinh trang cua 1 xe: moi moc AI quet anh (dang ky luc mua bao
     * hiem, tham dinh thiet hai) + cac lan giam dinh vien sua tay, moi nhat truoc.
     */
    @GetMapping("/{plate}/condition-history")
    public List<ConditionEntryDto> conditionHistory(@PathVariable String plate) {
        return service.conditionHistory(plate).stream().map(ConditionEntryDto::from).toList();
    }

    /** Lich su tinh trang theo id xe (giao dien dung id de URL khong lo bien so). */
    @GetMapping("/by-id/{id}/condition-history")
    public List<ConditionEntryDto> conditionHistoryById(@PathVariable String id) {
        return service.conditionHistoryByVehicleId(id).stream().map(ConditionEntryDto::from).toList();
    }

    /** 1 moc lich su tinh trang xe (khong tra bien so tho). */
    public record ConditionEntryDto(String source, String summary, List<String> details,
                                    String claimId, String createdAt) {
        static ConditionEntryDto from(com.aimotor.claim.model.VehicleConditionLog e) {
            return new ConditionEntryDto(e.getSource(), e.getSummary(),
                    e.getDetails() == null ? List.of() : e.getDetails(),
                    e.getClaimId(), e.getCreatedAt() == null ? null : e.getCreatedAt().toString());
        }
    }

    /**
     * Xac nhan xe goc truoc khi chup anh hu hai: nhap dung bien so + SDT + loai xe
     * da dang ky khi mua bao hiem -> he thong hien xe goc (thong tin + anh goc)
     * de nguoi dung xac nhan dung xe cua minh. Sai thong tin -> 403 chung chung,
     * khong tiet lo bien so co ton tai hay khong.
     */
    @GetMapping("/confirm")
    public ResponseEntity<?> confirm(@RequestParam("licensePlate") String licensePlate,
                                     @RequestParam("customerPhone") String customerPhone,
                                     @RequestParam("vehicleType") String vehicleType) {
        var result = service.checkIdentity(licensePlate, customerPhone, vehicleType);
        auditService.log("CONFIRM", VehicleService.normalizePlate(licensePlate),
                VehicleService.normalizePhone(customerPhone), vehicleType,
                result.plateMatch(), result.phoneMatch(), result.typeMatch(), result.passed(),
                result.passed() ? "Xác nhận xe gốc thành công." : "Thông tin không khớp với hồ sơ xe gốc.", null);
        if (!result.passed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Thông tin không khớp với hồ sơ xe. Kiểm tra lại biển số, loại xe và SĐT."));
        }
        return ResponseEntity.ok(VehicleConfirmDto.from(result.vehicle()));
    }

    /** Ảnh goc cua xe (chi dung id xe + so thu tu, khong de bien so lo trong URL). */
    @GetMapping("/photo/{vehicleId}/{index}")
    public ResponseEntity<Resource> baselinePhoto(@PathVariable String vehicleId,
                                                  @PathVariable int index) throws Exception {
        var vehicleOpt = service.findById(vehicleId);
        if (vehicleOpt.isEmpty()) return ResponseEntity.notFound().build();
        List<String> paths = vehicleOpt.get().getBaselinePhotoPaths();
        if (paths == null || index < 0 || index >= paths.size()) return ResponseEntity.notFound().build();
        Path file = Paths.get(paths.get(index));
        if (!Files.exists(file)) return ResponseEntity.notFound().build();
        String name = file.getFileName().toString().toLowerCase();
        MediaType type = name.endsWith(".png") ? MediaType.IMAGE_PNG
                : name.endsWith(".webp") ? MediaType.parseMediaType("image/webp")
                : MediaType.IMAGE_JPEG;
        byte[] bytes = Files.readAllBytes(file);
        return ResponseEntity.ok().contentType(type).body(new ByteArrayResource(bytes));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CustomerVehicle> register(
            @RequestParam("ownerName") String ownerName,
            @RequestParam(value = "ownerDateOfBirth", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate ownerDateOfBirth,
            @RequestParam("licensePlate") String licensePlate,
            @RequestParam("customerPhone") String customerPhone,
            @RequestParam("vehicleType") String vehicleType,
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "model", required = false) String model,
            @RequestParam(value = "year", required = false, defaultValue = "0") int year,
            @RequestParam(value = "color", required = false) String color,
            @RequestParam(value = "baselinePhotos", required = false) MultipartFile[] baselinePhotos) throws Exception {
        CustomerVehicle saved = service.register(ownerName, ownerDateOfBirth, licensePlate, customerPhone, vehicleType,
                brand, model, year, color, baselinePhotos);
        return ResponseEntity.status(HttpStatus.CREATED).body(VehicleService.maskedCopy(saved));
    }

    // ================= Dang ky CHO QUET (quet anh goc chay nen) =================

    /**
     * Gui dang ky xe: luu tam + AI quet anh goc o nen, tra ve ngay o trang thai
     * SCANNING. Nguoi dung thoat ra lam viec khac duoc; quet xong chuong bao.
     */
    @PostMapping(value = "/pending", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PendingDto> submitPending(
            @RequestParam("ownerName") String ownerName,
            @RequestParam(value = "ownerDateOfBirth", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate ownerDateOfBirth,
            @RequestParam("licensePlate") String licensePlate,
            @RequestParam("customerPhone") String customerPhone,
            @RequestParam("vehicleType") String vehicleType,
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "model", required = false) String model,
            @RequestParam(value = "year", required = false, defaultValue = "0") int year,
            @RequestParam(value = "color", required = false) String color,
            @RequestParam(value = "baselinePhotos", required = false) MultipartFile[] baselinePhotos) throws Exception {
        PendingRegistration saved = service.submitRegistration(ownerName, ownerDateOfBirth, licensePlate,
                customerPhone, vehicleType, brand, model, year, color, baselinePhotos);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(PendingDto.from(saved));
    }

    /** Danh sach dang ky dang cho quet (bien so + SDT da che). */
    @GetMapping("/pending")
    public List<PendingDto> listPending() {
        return service.listPending().stream().map(PendingDto::from).toList();
    }

    /** Bam Luu: dang ky cho da quet dat -> thanh ho so xe that. */
    @PostMapping("/pending/{id}/confirm")
    public ResponseEntity<CustomerVehicle> confirmPending(@PathVariable String id) throws Exception {
        CustomerVehicle saved = service.confirmPending(id);
        return ResponseEntity.status(HttpStatus.CREATED).body(VehicleService.maskedCopy(saved));
    }

    /** Xoa 1 dang ky cho + anh tam. */
    @DeleteMapping("/pending/{id}")
    public Map<String, Object> deletePending(@PathVariable String id) {
        service.deletePending(id);
        return Map.of("ok", true);
    }

    /** Anh goc tam cua dang ky cho (de xem lai truoc khi bam Luu). */
    @GetMapping("/pending/{id}/photo/{index}")
    public ResponseEntity<Resource> pendingPhoto(@PathVariable String id,
                                                 @PathVariable int index) throws Exception {
        var pendingOpt = service.findPending(id);
        if (pendingOpt.isEmpty()) return ResponseEntity.notFound().build();
        List<String> paths = pendingOpt.get().getPhotoPaths();
        if (paths == null || index < 0 || index >= paths.size()) return ResponseEntity.notFound().build();
        Path file = Paths.get(paths.get(index));
        if (!Files.exists(file)) return ResponseEntity.notFound().build();
        String name = file.getFileName().toString().toLowerCase();
        MediaType type = name.endsWith(".png") ? MediaType.IMAGE_PNG
                : name.endsWith(".webp") ? MediaType.parseMediaType("image/webp")
                : MediaType.IMAGE_JPEG;
        byte[] bytes = Files.readAllBytes(file);
        return ResponseEntity.ok().contentType(type).body(new ByteArrayResource(bytes));
    }

    /** Dang ky cho tra ve giao dien: bien so + SDT da che, kem trang thai quet + ket qua. */
    public record PendingDto(String id, String ownerName, String ownerDateOfBirth,
                             String licensePlate, String customerPhone, String vehicleType,
                             String brand, String model, int year, String color,
                             List<String> photoUrls, String status, String scanError,
                             String scanNote, List<CustomerVehicle.BaselineDefect> defects,
                             String createdAt, String updatedAt) {
        static PendingDto from(PendingRegistration p) {
            List<String> urls = new ArrayList<>();
            List<String> paths = p.getPhotoPaths() == null ? List.of() : p.getPhotoPaths();
            for (int i = 0; i < paths.size(); i++) {
                urls.add("/api/vehicles/pending/" + p.getId() + "/photo/" + i);
            }
            return new PendingDto(p.getId(), p.getOwnerName(),
                    p.getOwnerDateOfBirth() == null ? null
                            : p.getOwnerDateOfBirth().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                    VehicleService.maskPlate(p.getLicensePlate()),
                    VehicleService.maskPhone(p.getCustomerPhone()),
                    p.getVehicleType(), p.getBrand(), p.getModel(), p.getYear(), p.getColor(),
                    urls, p.getStatus(), p.getScanError(), p.getScanNote(),
                    p.getDefects() == null ? List.of() : p.getDefects(),
                    p.getCreatedAt() == null ? null : p.getCreatedAt().toString(),
                    p.getUpdatedAt() == null ? null : p.getUpdatedAt().toString());
        }
    }

    /**
     * Ho so xe day du theo id (khong che) — chi dung cho form chinh sua ho so
     * cua nhan vien, can SDT that de sua. Cac man hinh hien thi van dung ban che.
     */
    @GetMapping("/by-id/{id}")
    public ResponseEntity<?> getById(@PathVariable String id) {
        return service.findById(id)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "Không tìm thấy hồ sơ xe.")));
    }

    /** Chinh sua thong tin ho so xe (bien so khong sua — muon doi bien so thi xoa va dang ky lai). */
    @PutMapping("/{id}")
    public ResponseEntity<CustomerVehicle> update(
            @PathVariable String id,
            @RequestParam("ownerName") String ownerName,
            @RequestParam(value = "ownerDateOfBirth", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate ownerDateOfBirth,
            @RequestParam("customerPhone") String customerPhone,
            @RequestParam("vehicleType") String vehicleType,
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "model", required = false) String model,
            @RequestParam(value = "year", required = false, defaultValue = "0") int year,
            @RequestParam(value = "color", required = false) String color) {
        CustomerVehicle updated = service.updateVehicle(id, ownerName, ownerDateOfBirth, customerPhone,
                vehicleType, brand, model, year, color);
        return ResponseEntity.ok(VehicleService.maskedCopy(updated));
    }

    /** Xoa han 1 ho so xe + anh goc cua xe (lich su tham dinh van giu). */
    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable String id) {
        service.deleteVehicle(id);
        return Map.of("ok", true);
    }

    /** Xe goc tra ve cho buoc xac nhan: bien so + SDT da che, kem link anh goc + loi co san. */
    public record VehicleConfirmDto(String vehicleId, String ownerName, String ownerDateOfBirth,
                                    String licensePlate,
                                    String customerPhone, String vehicleType, String brand, String model,
                                    int year, String color, List<String> baselinePhotoUrls,
                                    String registeredAt,
                                    List<CustomerVehicle.BaselineDefect> baselineDefects,
                                    String baselineScanNote) {
        static VehicleConfirmDto from(CustomerVehicle v) {
            List<String> urls = new ArrayList<>();
            List<String> paths = v.getBaselinePhotoPaths() == null ? List.of() : v.getBaselinePhotoPaths();
            for (int i = 0; i < paths.size(); i++) {
                urls.add("/api/vehicles/photo/" + v.getId() + "/" + i);
            }
            return new VehicleConfirmDto(v.getId(), v.getOwnerName(),
                    v.getOwnerDateOfBirth() == null ? null
                            : v.getOwnerDateOfBirth().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                    VehicleService.maskPlate(v.getLicensePlate()),
                    VehicleService.maskPhone(v.getCustomerPhone()),
                    v.getVehicleType(), v.getBrand(), v.getModel(), v.getYear(), v.getColor(),
                    urls, v.getCreatedAt() == null ? null : v.getCreatedAt().toString(),
                    v.getBaselineDefects() == null ? List.of() : v.getBaselineDefects(),
                    v.getBaselineScanNote());
        }
    }
}
