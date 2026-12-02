package com.aimotor.claim.service;

import com.aimotor.claim.model.CustomerVehicle;
import com.aimotor.claim.model.PendingRegistration;
import com.aimotor.claim.model.VehicleConditionLog;
import com.aimotor.claim.repository.CustomerVehicleRepository;
import com.aimotor.claim.repository.PendingRegistrationRepository;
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
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Ho so xe goc + xac minh danh tinh xe (bien so + SDT + loai xe). */
@Service
public class VehicleService {

    private static final Logger log = LoggerFactory.getLogger(VehicleService.class);

    private final CustomerVehicleRepository repository;
    private final ImagePreprocessingService imageService;
    private final GeminiService geminiService;
    private final VehicleConditionLogRepository conditionLogRepository;
    private final PendingRegistrationRepository pendingRepository;

    @Value("${app.storage.vehicle-dir:./storage/vehicles}")
    private String vehicleDir;

    @Value("${app.storage.pending-dir:./storage/pending}")
    private String pendingDir;

    /** Luong quet anh goc o nen: gui dang ky xong tra ve ngay, AI quet o day,
     *  xong thi cap nhat trang thai — giao dien hien chuong bao. */
    private final ExecutorService scanExecutor = Executors.newFixedThreadPool(2);

    @PreDestroy
    void shutdownScanExecutor() {
        scanExecutor.shutdownNow();
    }

    public VehicleService(CustomerVehicleRepository repository,
                          ImagePreprocessingService imageService,
                          GeminiService geminiService,
                          VehicleConditionLogRepository conditionLogRepository,
                          PendingRegistrationRepository pendingRepository) {
        this.repository = repository;
        this.imageService = imageService;
        this.geminiService = geminiService;
        this.conditionLogRepository = conditionLogRepository;
        this.pendingRepository = pendingRepository;
    }

    /** Chuan hoa bien so: viet hoa, bo khoang trang / gach ngang / cham. */
    public static String normalizePlate(String plate) {
        if (plate == null) return "";
        return plate.toUpperCase().replaceAll("[\\s.\\-]", "");
    }

    /** Chuan hoa SDT: chi giu chu so. */
    public static String normalizePhone(String phone) {
        if (phone == null) return "";
        return phone.replaceAll("[^0-9]", "");
    }

    /**
     * Chuan hoa ten hang xe de so sanh hang AI doc duoc trong anh voi hang da
     * khai: bo dau, bo ky tu la, gop cac cach go khac nhau cua cung 1 hang
     * (VD: Mercedes / Mercedes-Benz / Merc deu ve "mercedesbenz").
     */
    static String normalizeBrand(String brand) {
        if (brand == null) return "";
        String s = java.text.Normalizer.normalize(brand.trim().toLowerCase(java.util.Locale.ROOT),
                        java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd')
                .replaceAll("[^a-z0-9]", "");
        return switch (s) {
            case "mercedes", "merc" -> "mercedesbenz";
            default -> s;
        };
    }

    /** Che bien so khi hien thi: giu 3 ky tu dau + 2 ky tu cuoi, giua thay bang *. VD: 30A12345 -> 30A***45. */
    public static String maskPlate(String plate) {
        String p = normalizePlate(plate);
        if (p.isEmpty()) return "";
        if (p.length() <= 2) return "*".repeat(p.length());
        if (p.length() <= 5) return p.charAt(0) + "*".repeat(p.length() - 2) + p.charAt(p.length() - 1);
        return p.substring(0, 3) + "*".repeat(p.length() - 5) + p.substring(p.length() - 2);
    }

    /** Che SDT khi hien thi: giu 3 so dau + 2 so cuoi. VD: 0901234567 -> 090*****67. */
    public static String maskPhone(String phone) {
        String p = normalizePhone(phone);
        if (p.isEmpty()) return "";
        if (p.length() <= 2) return "*".repeat(p.length());
        if (p.length() <= 5) return p.charAt(0) + "*".repeat(p.length() - 2) + p.charAt(p.length() - 1);
        return p.substring(0, 3) + "*".repeat(p.length() - 5) + p.substring(p.length() - 2);
    }

    /** Ket qua kiem tra danh tinh: tung muc khop hay khong + xe goc neu tim thay. */
    public record IdentityResult(boolean plateMatch, boolean phoneMatch, boolean typeMatch,
                                 CustomerVehicle vehicle) {
        public boolean passed() { return plateMatch && phoneMatch && typeMatch; }
    }

    /** Kiem tra danh tinh: dung bien so + dung SDT + dung loai xe moi khop. */
    public IdentityResult checkIdentity(String licensePlate, String customerPhone, String vehicleType) {
        String plate = normalizePlate(licensePlate);
        String phone = normalizePhone(customerPhone);
        var vehicleOpt = findByPlate(plate);
        boolean plateMatch = vehicleOpt.isPresent();
        boolean phoneMatch = vehicleOpt.map(v -> phone.equals(v.getCustomerPhone())).orElse(false);
        boolean typeMatch = vehicleOpt.map(v -> vehicleType != null
                && v.getVehicleType().equalsIgnoreCase(vehicleType.trim())).orElse(false);
        return new IdentityResult(plateMatch, phoneMatch, typeMatch, vehicleOpt.orElse(null));
    }

    /** Ban sao chi de hien thi: bien so + SDT da che, cac truong khac giu nguyen. */
    public static CustomerVehicle maskedCopy(CustomerVehicle v) {
        CustomerVehicle c = new CustomerVehicle();
        c.setId(v.getId());
        c.setOwnerName(v.getOwnerName());
        c.setOwnerDateOfBirth(v.getOwnerDateOfBirth());
        c.setLicensePlate(maskPlate(v.getLicensePlate()));
        c.setCustomerPhone(maskPhone(v.getCustomerPhone()));
        c.setVehicleType(v.getVehicleType());
        c.setBrand(v.getBrand());
        c.setModel(v.getModel());
        c.setYear(v.getYear());
        c.setColor(v.getColor());
        c.setBaselinePhotoPaths(v.getBaselinePhotoPaths());
        c.setBaselineDefects(v.getBaselineDefects());
        c.setBaselineScanNote(v.getBaselineScanNote());
        c.setCreatedAt(v.getCreatedAt());
        return c;
    }

    public CustomerVehicle register(String ownerName, java.time.LocalDate ownerDateOfBirth,
                                    String licensePlate, String customerPhone, String vehicleType,
                                    String brand, String model, int year, String color,
                                    MultipartFile[] baselinePhotos) throws IOException {
        String plate = normalizePlate(licensePlate);
        String phone = normalizePhone(customerPhone);
        if (ownerName == null || ownerName.isBlank() || ownerDateOfBirth == null
                || plate.isBlank() || phone.isBlank()
                || vehicleType == null || vehicleType.isBlank()) {
            throw new IllegalArgumentException("Thiếu tên chủ xe, ngày sinh, biển số, SĐT hoặc loại xe.");
        }
        if (ownerDateOfBirth.isAfter(java.time.LocalDate.now())) {
            throw new IllegalArgumentException("Ngày sinh không được lớn hơn ngày hiện tại.");
        }
        if (repository.existsByLicensePlate(plate)) {
            throw new IllegalArgumentException("Biển số " + plate + " đã có hồ sơ xe. Dùng chức năng cập nhật hoặc dùng biển số khác.");
        }
        // ---- Quet anh goc bang AI truoc khi nhan ho so ----
        // Bien so trong anh phai khop bien so da nhap, cac anh phai cung 1 xe va
        // khop thong tin da khai; sai thi TU CHOI dang ky. AI dong thoi ghi lai
        // cac loi nho co san lam moc tinh trang ban dau (luc tham dinh khong tinh tien loi cu).
        List<MultipartFile> photos = new ArrayList<>();
        if (baselinePhotos != null) {
            for (MultipartFile photo : baselinePhotos) {
                if (photo != null && !photo.isEmpty()) {
                    imageService.validateImage(photo);
                    photos.add(photo);
                }
            }
        }
        if (photos.isEmpty()) {
            throw new IllegalArgumentException("Hãy chụp ảnh gốc của xe lúc mua bảo hiểm (4 góc ngoại thất + biển số + cốp) để AI quét đối chiếu.");
        }
        List<String> baselineBase64 = new ArrayList<>();
        for (MultipartFile photo : photos) {
            baselineBase64.add(imageService.toBase64(photo));
        }
        GeminiService.BaselineScanResult scan = geminiService.scanBaseline(
                vehicleType.trim(), color, brand, model, year, baselineBase64);
        if (!scan.plateReadable() || scan.plateDetected() == null || scan.plateDetected().isBlank()) {
            throw new IllegalArgumentException("AI không đọc được biển số trong ảnh gốc. Hãy chụp rõ biển số (thẳng, đủ sáng) rồi đăng ký lại.");
        }
        if (!normalizePlate(scan.plateDetected()).equals(plate)) {
            throw new IllegalArgumentException("Biển số trong ảnh không khớp biển số đã nhập. Kiểm tra lại ảnh biển số và biển số đã gõ, rồi đăng ký lại.");
        }
        // Hang xe: AI chi DOC hang trong anh, backend tu so sanh voi hang da khai
        // (khong de AI tu phan khop/sai — de AI phan thi de lot khi khai sai hang).
        // AI khong xac dinh duoc hang (brandDetected rong) thi bo qua muc nay,
        // nhan xet cua AI se ghi ro trong ghi chu quet.
        if (brand != null && !brand.isBlank()
                && scan.brandDetected() != null && !scan.brandDetected().isBlank()
                && !normalizeBrand(scan.brandDetected()).equals(normalizeBrand(brand))) {
            throw new IllegalArgumentException("Xe trong ảnh là hãng " + scan.brandDetected().trim()
                    + " nhưng bạn khai hãng " + brand.trim() + ". Kiểm tra lại hãng xe và ảnh rồi đăng ký lại.");
        }
        if (!scan.sameCar()) {
            throw new IllegalArgumentException("Các ảnh gốc không phải cùng 1 xe. Hãy chụp lại toàn bộ ảnh của đúng 1 chiếc xe rồi đăng ký lại.");
        }
        if (!scan.carMatchesInfo()) {
            throw new IllegalArgumentException("Xe trong ảnh không khớp thông tin đã khai (loại xe / màu / hãng). Kiểm tra lại thông tin và ảnh rồi đăng ký lại.");
        }
        // Quet dat -> moi luu anh xuong dia (dang ky that bai khong de lai file rac).
        List<String> photoPaths = new ArrayList<>();
        for (MultipartFile photo : photos) {
            photoPaths.add(imageService.storeFile(photo, Paths.get(vehicleDir, plate)));
        }
        List<CustomerVehicle.BaselineDefect> defects = new ArrayList<>();
        if (scan.defects() != null) {
            for (GeminiService.BaselineDefectItem d : scan.defects()) {
                if (d != null && d.partName() != null && !d.partName().isBlank()) {
                    defects.add(new CustomerVehicle.BaselineDefect(d.partName(), d.description()));
                }
            }
        }
        CustomerVehicle vehicle = new CustomerVehicle();
        vehicle.setOwnerName(ownerName.trim());
        vehicle.setOwnerDateOfBirth(ownerDateOfBirth);
        vehicle.setLicensePlate(plate);
        vehicle.setCustomerPhone(phone);
        vehicle.setVehicleType(vehicleType.trim());
        vehicle.setBrand(brand);
        vehicle.setModel(model);
        vehicle.setYear(year);
        vehicle.setColor(color);
        vehicle.setBaselinePhotoPaths(photoPaths);
        vehicle.setBaselineDefects(defects);
        vehicle.setBaselineScanNote(scan.note());
        CustomerVehicle saved = repository.save(vehicle);
        // Ghi moc tinh trang ban dau vao lich su tinh trang xe (loi ghi log khong lam hong dang ky).
        try {
            VehicleConditionLog entry = new VehicleConditionLog();
            entry.setVehicleId(saved.getId());
            entry.setLicensePlate(plate);
            entry.setSource("REGISTRATION");
            entry.setSummary("Đăng ký mua bảo hiểm — AI đã quét ảnh gốc: biển số khớp, cùng 1 xe, khớp thông tin đã khai."
                    + (defects.isEmpty() ? " Không phát hiện lỗi có sẵn." : " Ghi nhận " + defects.size() + " lỗi có sẵn."));
            List<String> details = new ArrayList<>();
            if (defects.isEmpty()) {
                details.add("Không phát hiện lỗi có sẵn trên xe.");
            } else {
                for (CustomerVehicle.BaselineDefect d : defects) {
                    details.add(d.getPartName() + ": " + d.getDescription());
                }
            }
            if (scan.note() != null && !scan.note().isBlank()) details.add("Nhận xét của AI: " + scan.note());
            entry.setDetails(details);
            conditionLogRepository.save(entry);
        } catch (Exception e) {
            log.warn("Khong ghi duoc moc tinh trang ban dau cho xe {}: {}", plate, e.getMessage());
        }
        return saved;
    }

    // ================= Dang ky CHO QUET (quet anh goc chay nen) =================

    /**
     * Gui dang ky xe: kiem tra thong tin co ban, luu tam anh + ho so o trang
     * thai SCANNING roi tra ve ngay; AI quet anh goc o nen. Quet xong giao dien
     * bao chuong, nguoi dung xem ket qua va bam Luu (confirmPending) moi thanh
     * ho so xe that.
     */
    public PendingRegistration submitRegistration(String ownerName, java.time.LocalDate ownerDateOfBirth,
                                                  String licensePlate, String customerPhone, String vehicleType,
                                                  String brand, String model, int year, String color,
                                                  MultipartFile[] baselinePhotos) throws IOException {
        String plate = normalizePlate(licensePlate);
        String phone = normalizePhone(customerPhone);
        if (ownerName == null || ownerName.isBlank() || ownerDateOfBirth == null
                || plate.isBlank() || phone.isBlank()
                || vehicleType == null || vehicleType.isBlank()) {
            throw new IllegalArgumentException("Thiếu tên chủ xe, ngày sinh, biển số, SĐT hoặc loại xe.");
        }
        if (ownerDateOfBirth.isAfter(java.time.LocalDate.now())) {
            throw new IllegalArgumentException("Ngày sinh không được lớn hơn ngày hiện tại.");
        }
        if (repository.existsByLicensePlate(plate)) {
            throw new IllegalArgumentException("Biển số " + plate + " đã có hồ sơ xe. Dùng chức năng cập nhật hoặc dùng biển số khác.");
        }
        if (pendingRepository.existsByLicensePlate(plate)) {
            throw new IllegalArgumentException("Biển số " + plate + " đang có 1 đăng ký chờ quét. Xem kết quả quét ở mục Đăng ký đang chờ (hoặc xóa đăng ký chờ đó) rồi đăng ký lại.");
        }
        List<MultipartFile> photos = new ArrayList<>();
        if (baselinePhotos != null) {
            for (MultipartFile photo : baselinePhotos) {
                if (photo != null && !photo.isEmpty()) {
                    imageService.validateImage(photo);
                    photos.add(photo);
                }
            }
        }
        if (photos.isEmpty()) {
            throw new IllegalArgumentException("Hãy chụp ảnh gốc của xe lúc mua bảo hiểm (4 góc ngoại thất + biển số + cốp) để AI quét đối chiếu.");
        }
        PendingRegistration pending = new PendingRegistration();
        pending.setId(UUID.randomUUID().toString());
        pending.setOwnerName(ownerName.trim());
        pending.setOwnerDateOfBirth(ownerDateOfBirth);
        pending.setLicensePlate(plate);
        pending.setCustomerPhone(phone);
        pending.setVehicleType(vehicleType.trim());
        pending.setBrand(brand);
        pending.setModel(model);
        pending.setYear(year);
        pending.setColor(color);
        pending.setStatus(PendingRegistration.STATUS_SCANNING);
        // Luu anh xuong dia ngay (AI quet o nen doc tu dia, khong giu MultipartFile).
        List<String> photoPaths = new ArrayList<>();
        for (MultipartFile photo : photos) {
            photoPaths.add(imageService.storeFile(photo, Paths.get(pendingDir, pending.getId())));
        }
        pending.setPhotoPaths(photoPaths);
        PendingRegistration saved = pendingRepository.save(pending);
        scanExecutor.submit(() -> runScanAsync(saved));
        return saved;
    }

    /** AI quet anh goc o nen cho 1 dang ky cho; xong thi ghi trang thai + ket qua. */
    private void runScanAsync(PendingRegistration pending) {
        try {
            List<String> baselineBase64 = new ArrayList<>();
            for (String path : pending.getPhotoPaths()) {
                baselineBase64.add(imageService.fileToBase64(Paths.get(path)));
            }
            GeminiService.BaselineScanResult scan = geminiService.scanBaseline(
                    pending.getVehicleType(), pending.getColor(), pending.getBrand(),
                    pending.getModel(), pending.getYear(), baselineBase64);
            String error = checkScanResult(scan, pending.getLicensePlate(), pending.getBrand());
            if (error != null) {
                pending.setStatus(PendingRegistration.STATUS_SCAN_FAILED);
                pending.setScanError(error);
                pending.setScanNote(scan.note());
            } else {
                List<CustomerVehicle.BaselineDefect> defects = new ArrayList<>();
                if (scan.defects() != null) {
                    for (GeminiService.BaselineDefectItem d : scan.defects()) {
                        if (d != null && d.partName() != null && !d.partName().isBlank()) {
                            defects.add(new CustomerVehicle.BaselineDefect(d.partName(), d.description()));
                        }
                    }
                }
                pending.setStatus(PendingRegistration.STATUS_SCAN_OK);
                pending.setScanError(null);
                pending.setScanNote(scan.note());
                pending.setDefects(defects);
            }
        } catch (Exception e) {
            log.warn("AI loi khi quet anh goc cho dang ky cho {}: {}", pending.getId(), e.getMessage());
            pending.setStatus(PendingRegistration.STATUS_SCAN_FAILED);
            pending.setScanError("AI gặp lỗi khi quét ảnh gốc: " + e.getMessage() + ". Hãy xóa đăng ký chờ này rồi đăng ký lại.");
        }
        pendingRepository.save(pending);
    }

    /** Kiem tra ket qua quet anh goc (cung quy tac voi register). Tra ve loi tieng Viet, hoac null neu dat. */
    private String checkScanResult(GeminiService.BaselineScanResult scan, String plate, String brand) {
        if (!scan.plateReadable() || scan.plateDetected() == null || scan.plateDetected().isBlank()) {
            return "AI không đọc được biển số trong ảnh gốc. Hãy chụp rõ biển số (thẳng, đủ sáng) rồi đăng ký lại.";
        }
        if (!normalizePlate(scan.plateDetected()).equals(plate)) {
            return "Biển số trong ảnh không khớp biển số đã nhập. Kiểm tra lại ảnh biển số và biển số đã gõ, rồi đăng ký lại.";
        }
        if (brand != null && !brand.isBlank()
                && scan.brandDetected() != null && !scan.brandDetected().isBlank()
                && !normalizeBrand(scan.brandDetected()).equals(normalizeBrand(brand))) {
            return "Xe trong ảnh là hãng " + scan.brandDetected().trim()
                    + " nhưng bạn khai hãng " + brand.trim() + ". Kiểm tra lại hãng xe và ảnh rồi đăng ký lại.";
        }
        if (!scan.sameCar()) {
            return "Các ảnh gốc không phải cùng 1 xe. Hãy chụp lại toàn bộ ảnh của đúng 1 chiếc xe rồi đăng ký lại.";
        }
        if (!scan.carMatchesInfo()) {
            return "Xe trong ảnh không khớp thông tin đã khai (loại xe / màu / hãng). Kiểm tra lại thông tin và ảnh rồi đăng ký lại.";
        }
        return null;
    }

    /**
     * Luu dang ky cho (da quet dat) thanh ho so xe that: chuyen anh tu thu muc
     * tam sang thu muc xe, ghi moc tinh trang ban dau, xoa dang ky cho.
     */
    public CustomerVehicle confirmPending(String pendingId) throws IOException {
        PendingRegistration pending = pendingRepository.findById(pendingId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đăng ký chờ."));
        if (!PendingRegistration.STATUS_SCAN_OK.equals(pending.getStatus())) {
            throw new IllegalArgumentException(PendingRegistration.STATUS_SCANNING.equals(pending.getStatus())
                    ? "AI vẫn đang quét ảnh gốc. Chờ quét xong rồi bấm Lưu."
                    : "Đăng ký này quét không đạt nên chưa lưu được. Xem lý do rồi xóa đăng ký chờ và đăng ký lại.");
        }
        if (repository.existsByLicensePlate(pending.getLicensePlate())) {
            throw new IllegalArgumentException("Biển số " + pending.getLicensePlate() + " đã có hồ sơ xe.");
        }
        // Chuyen anh goc tu thu muc tam sang thu muc xe that.
        Path targetDir = Paths.get(vehicleDir, pending.getLicensePlate());
        Files.createDirectories(targetDir);
        List<String> photoPaths = new ArrayList<>();
        for (String path : pending.getPhotoPaths()) {
            Path src = Paths.get(path);
            Path dst = targetDir.resolve(src.getFileName());
            if (Files.exists(src)) {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
            }
            photoPaths.add(dst.toString());
        }
        CustomerVehicle vehicle = new CustomerVehicle();
        vehicle.setOwnerName(pending.getOwnerName());
        vehicle.setOwnerDateOfBirth(pending.getOwnerDateOfBirth());
        vehicle.setLicensePlate(pending.getLicensePlate());
        vehicle.setCustomerPhone(pending.getCustomerPhone());
        vehicle.setVehicleType(pending.getVehicleType());
        vehicle.setBrand(pending.getBrand());
        vehicle.setModel(pending.getModel());
        vehicle.setYear(pending.getYear());
        vehicle.setColor(pending.getColor());
        vehicle.setBaselinePhotoPaths(photoPaths);
        vehicle.setBaselineDefects(pending.getDefects() == null ? List.of() : pending.getDefects());
        vehicle.setBaselineScanNote(pending.getScanNote());
        CustomerVehicle saved = repository.save(vehicle);
        try {
            VehicleConditionLog entry = new VehicleConditionLog();
            entry.setVehicleId(saved.getId());
            entry.setLicensePlate(pending.getLicensePlate());
            entry.setSource("REGISTRATION");
            List<CustomerVehicle.BaselineDefect> defects = vehicle.getBaselineDefects();
            entry.setSummary("Đăng ký mua bảo hiểm — AI đã quét ảnh gốc: biển số khớp, cùng 1 xe, khớp thông tin đã khai."
                    + (defects.isEmpty() ? " Không phát hiện lỗi có sẵn." : " Ghi nhận " + defects.size() + " lỗi có sẵn."));
            List<String> details = new ArrayList<>();
            if (defects.isEmpty()) {
                details.add("Không phát hiện lỗi có sẵn trên xe.");
            } else {
                for (CustomerVehicle.BaselineDefect d : defects) {
                    details.add(d.getPartName() + ": " + d.getDescription());
                }
            }
            if (pending.getScanNote() != null && !pending.getScanNote().isBlank()) {
                details.add("Nhận xét của AI: " + pending.getScanNote());
            }
            entry.setDetails(details);
            conditionLogRepository.save(entry);
        } catch (Exception e) {
            log.warn("Khong ghi duoc moc tinh trang ban dau cho xe {}: {}", pending.getLicensePlate(), e.getMessage());
        }
        deletePendingFiles(pending);
        pendingRepository.deleteById(pending.getId());
        return saved;
    }

    /** Xoa 1 dang ky cho + anh tam cua no. */
    public void deletePending(String pendingId) {
        PendingRegistration pending = pendingRepository.findById(pendingId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đăng ký chờ."));
        pendingRepository.deleteById(pending.getId());
        deletePendingFiles(pending);
    }

    private void deletePendingFiles(PendingRegistration pending) {
        try {
            Path dir = Paths.get(pendingDir, pending.getId());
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
            log.warn("Không xóa được thư mục ảnh tạm của đăng ký chờ {}: {}", pending.getId(), e.getMessage());
        }
    }

    public List<PendingRegistration> listPending() {
        return pendingRepository.findAll();
    }

    public Optional<PendingRegistration> findPending(String id) {
        return pendingRepository.findById(id);
    }

    /** Lich su tinh trang cua 1 xe theo bien so (moi nhat truoc). */
    public List<VehicleConditionLog> conditionHistory(String licensePlate) {
        return conditionLogRepository.findByLicensePlateOrderByCreatedAtDesc(normalizePlate(licensePlate));
    }

    /** Lich su tinh trang theo id xe (de URL khong lo bien so). */
    public List<VehicleConditionLog> conditionHistoryByVehicleId(String vehicleId) {
        return findById(vehicleId)
                .map(v -> conditionLogRepository.findByLicensePlateOrderByCreatedAtDesc(v.getLicensePlate()))
                .orElse(List.of());
    }

    public Optional<CustomerVehicle> findByPlate(String licensePlate) {
        return repository.findByLicensePlate(normalizePlate(licensePlate));
    }

    public Optional<CustomerVehicle> findById(String id) {
        if (id == null) return Optional.empty();
        return repository.findById(id);
    }

    public List<CustomerVehicle> listAll() {
        return repository.findAll();
    }

    /**
     * Chinh sua ho so xe da dang ky (sua thong tin khai sai: ten chu xe, ngay
     * sinh, SDT, loai xe, hang/dong/nam, mau). Bien so la khoa dinh danh nen
     * KHONG sua o day — muon doi bien so thi xoa ho so va dang ky lai (AI quet
     * lai anh goc). Sua thong tin khong quet lai anh.
     */
    public CustomerVehicle updateVehicle(String id, String ownerName, java.time.LocalDate ownerDateOfBirth,
                                         String customerPhone, String vehicleType,
                                         String brand, String model, int year, String color) {
        CustomerVehicle v = findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy hồ sơ xe."));
        String phone = normalizePhone(customerPhone);
        if (ownerName == null || ownerName.isBlank() || ownerDateOfBirth == null
                || phone.isBlank() || vehicleType == null || vehicleType.isBlank()) {
            throw new IllegalArgumentException("Thiếu tên chủ xe, ngày sinh, SĐT hoặc loại xe.");
        }
        if (ownerDateOfBirth.isAfter(java.time.LocalDate.now())) {
            throw new IllegalArgumentException("Ngày sinh không được lớn hơn ngày hiện tại.");
        }
        v.setOwnerName(ownerName.trim());
        v.setOwnerDateOfBirth(ownerDateOfBirth);
        v.setCustomerPhone(phone);
        v.setVehicleType(vehicleType.trim());
        v.setBrand(brand == null ? null : brand.trim());
        v.setModel(model == null ? null : model.trim());
        v.setYear(year);
        v.setColor(color == null ? null : color.trim());
        return repository.save(v);
    }

    /**
     * Xoa han 1 ho so xe da dang ky + thu muc anh goc cua xe do. Lich su tham
     * dinh va lich su tinh trang cua bien so van duoc giu (ho so lich su).
     */
    public void deleteVehicle(String id) {
        CustomerVehicle v = findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy hồ sơ xe."));
        repository.deleteById(v.getId());
        // Xoa anh goc cua xe (best effort: loi xoa file chi ghi log, khong lam hong viec xoa ho so).
        try {
            java.nio.file.Path dir = Paths.get(vehicleDir, v.getLicensePlate());
            if (java.nio.file.Files.isDirectory(dir)) {
                try (var stream = java.nio.file.Files.walk(dir)) {
                    stream.sorted(java.util.Comparator.reverseOrder())
                            .forEach(p -> {
                                try {
                                    java.nio.file.Files.deleteIfExists(p);
                                } catch (IOException ignored) {
                                    // bo qua tung file loi
                                }
                            });
                }
            }
        } catch (Exception e) {
            log.warn("Không xóa được thư mục ảnh gốc của xe {}: {}", maskPlate(v.getLicensePlate()), e.getMessage());
        }
    }
}
