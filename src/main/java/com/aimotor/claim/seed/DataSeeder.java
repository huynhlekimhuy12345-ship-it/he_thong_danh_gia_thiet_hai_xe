package com.aimotor.claim.seed;

import com.aimotor.claim.model.ReferenceDamage;
import com.aimotor.claim.repository.ReferenceDamageRepository;
import com.aimotor.claim.service.ReferenceLibraryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Seed Kho anh mau du tru khi SQLite con trong.
 * Ảnh mau nam trong ./storage/reference-damages/ (da kem san 4 anh test).
 * Muon them anh mau: copy file anh vao thu muc do roi bam "Quet folder" o tab
 * Kho anh mau, hoac them bang trang Quan tri — app cung tu quet moi lan khoi dong.
 */
@Component
@Order(1)
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final ReferenceDamageRepository repository;
    private final ReferenceLibraryService referenceService;

    @Value("${app.storage.reference-dir:./storage/reference-damages}")
    private String referenceDir;

    @Value("${app.storage.vehicle-dir:./storage/vehicles}")
    private String vehicleDir;

    @Value("${app.storage.claim-dir:./storage/claims}")
    private String claimDir;

    public DataSeeder(ReferenceDamageRepository repository, ReferenceLibraryService referenceService) {
        this.repository = repository;
        this.referenceService = referenceService;
    }

    @Override
    public void run(String... args) throws Exception {
        Files.createDirectories(Paths.get(referenceDir));
        Files.createDirectories(Paths.get(vehicleDir));
        Files.createDirectories(Paths.get(claimDir));

        if (repository.count() == 0) {
            seedInitialReferences();
        } else {
            log.info("Kho anh mau da co {} anh, bo qua seed.", repository.count());
        }

        // Luon quet folder: anh nguoi dung tu tha vao folder se duoc nhan vao kho
        // o dang nhap (can bo sung metadata sau).
        try {
            int imported = referenceService.scanFolder().size();
            if (imported > 0) {
                log.info("Tu dong nhan {} anh mau moi tu folder {}.", imported, referenceDir);
            }
        } catch (Exception e) {
            log.warn("Khong quet duoc folder anh mau {}: {}", referenceDir, e.getMessage());
        }

        // Cap nhat nhan chi tiet tung anh mau (reference-labels.json): chi doi
        // mo ta khi mo ta hien tai khop nguyen van ban cu (chua bi sua tay),
        // nen khong de len sua doi cua nguoi dung va khong can reset DB.
        try {
            int updated = refreshReferenceLabels();
            if (updated > 0) {
                log.info("Da cap nhat nhan chi tiet cho {} anh mau.", updated);
            }
        } catch (Exception e) {
            log.warn("Khong cap nhat duoc nhan anh mau: {}", e.getMessage());
        }
    }

    private int refreshReferenceLabels() throws Exception {
        var resource = new org.springframework.core.io.ClassPathResource("reference-labels.json");
        if (!resource.exists()) return 0;
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = mapper.readTree(resource.getInputStream());
        // Doi chieu theo TEN FILE anh, khong theo ma REF: anh nhap qua quet
        // folder duoc danh ma noi tiep (REF_41, REF_42...) khac ma trong
        // DataSeeder (REF_30...), nen doi chieu theo ma se khong tim thay.
        java.util.Map<String, com.aimotor.claim.model.ReferenceDamage> byFileName = new java.util.HashMap<>();
        for (var row : repository.findAll()) {
            String p = row.getImagePath();
            if (p == null || p.isBlank()) continue;
            String name = p.replace("\\", "/");
            name = name.substring(name.lastIndexOf('/') + 1);
            byFileName.put(name, row);
        }
        int updated = 0;
        for (var node : root) {
            String imagePath = node.path("imagePath").asText("");
            String newDesc = node.path("newDescription").asText("");
            if (imagePath.isBlank() || newDesc.isBlank()) continue;
            String fileName = imagePath.replace("\\", "/");
            fileName = fileName.substring(fileName.lastIndexOf('/') + 1);
            var r = byFileName.get(fileName);
            if (r == null) continue;
            boolean changed = false;
            // Mo ta: chi doi khi khop nguyen van ban cu (chua sua tay).
            if (!newDesc.equals(r.getDescription())) {
                boolean untouched = false;
                for (var old : node.path("oldDescriptions")) {
                    if (old.asText("").equals(r.getDescription())) {
                        untouched = true;
                        break;
                    }
                }
                if (untouched) {
                    r.setDescription(newDesc);
                    changed = true;
                }
            }
            // Dau ~ / > truoc gia uoc tinh: dat theo file nhan (khong sua tay qua UI).
            String qualifier = node.path("priceQualifier").asText("");
            if (!qualifier.isEmpty() && !qualifier.equals(r.getPriceQualifier())) {
                r.setPriceQualifier(qualifier);
                changed = true;
            }
            if (!changed) continue;
            repository.save(r);
            updated++;
        }
        return updated;
    }

    private void seedInitialReferences() {
        List<ReferenceDamage> seeds = List.of(
                new ReferenceDamage("REF_01", "Cản trước", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: một vệt xước dài, mảnh trên góc cản trước màu trắng, sơn xước nhẹ, không móp không vỡ. Vết xước dài nhẹ trên lớp sơn cản trước, không móp, không vỡ. Chỉ cần sơn lại cục bộ.",
                        1_500_000, "storage/reference-damages/ref-01-bumper-scratch.jpg"),
                new ReferenceDamage("REF_02", "Cửa sau bên phụ", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cửa sau bên phụ móp lõm một vùng ở giữa dưới, kèm vài vệt xước sơn, tay nắm cửa còn nguyên. Cửa sau bên phụ móp vào trong một vùng lớn, sơn còn nguyên vẹn. Cần nắn kéo + sơn lại.",
                        4_500_000, "storage/reference-damages/ref-02-door-dent.jpg"),
                new ReferenceDamage("REF_03", "Đèn pha trái", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: đèn pha vỡ nát mặt kính, kính vỡ vụn rơi ra, vỏ đèn rách, bên trong đèn lộ ra. Đèn pha trái vỡ nát hoàn toàn, kính vỡ vụn, vỏ đèn rách. Bắt buộc thay mới cụm đèn.",
                        3_800_000, "storage/reference-damages/ref-03-headlight-broken.jpg"),
                new ReferenceDamage("REF_04", "Nắp capo", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: toàn bộ đầu xe dập nát: nắp capo nhăn gập, cản trước và lưới tản nhiệt vỡ nát, đèn pha bên phải vỡ, mảnh vỡ rơi xuống đường. Nắp capo bị dập nát, biến dạng nặng sau va chạm mạnh phía trước. Thay mới nắp capo + kiểm tra khung gầm.",
                        12_000_000, "storage/reference-damages/ref-04-hood-crushed.jpg"),
                // --- 14 case thuc te MoMo (nguon: momo.vn/bao-hiem-o-to/than-vo) ---
                // Luu y: "phi boi thuong" la TONG tien ca vu (toan bo thiet hai cua vu do),
                // gan cho vung hu hai chinh, khong phai bang gia theo tung mon.
                new ReferenceDamage("REF_05", "Động cơ (thủy kích)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: xe đứng trong nước ngập tới khoảng nửa bánh xe, nước chạm mép dưới cản trước; vỏ ngoài không thấy hư hại — hư động cơ do thủy kích không nhìn thấy qua ảnh. Case thực tế MoMo — Kia Seltos 2024 (PVI): xe bị ngập nước khi qua đoạn đường ngập sau mưa lớn, hư hỏng động cơ. Phí bảo hiểm 7.110.000đ/năm, bồi thường 42.000.000đ.",
                        42_000_000, "storage/reference-damages/ref-05-seltos-thuy-kich.jpg"),
                new ReferenceDamage("REF_06", "Đuôi xe (cản sau)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh góc đuôi bên phải: nắp cốp phần dưới móp dập nặng, góc cản sau móp, sơn rách; đèn hậu còn nguyên không vỡ. Case thực tế MoMo — Kia Carnival 2024 (PVI): va chạm khi lùi xe trong bãi đỗ đông, hư hỏng phần đuôi xe. Phí bảo hiểm 11.300.000đ/năm, bồi thường 32.000.000đ.",
                        32_000_000, "storage/reference-damages/ref-06-carnival-duoi-xe.jpg"),
                new ReferenceDamage("REF_07", "Thân xe (trầy xước, móp nhẹ)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: hông trái: cửa trước và cửa sau trầy xước vệt trắng ở nửa dưới, móp nhẹ; gương còn nguyên. Case thực tế MoMo — Honda HR-V 2024 (PVI): va chạm nhẹ với xe máy trong hẻm nhỏ, trầy xước và móp nhẹ. Phí bảo hiểm 7.100.000đ/năm, bồi thường 14.000.000đ.",
                        14_000_000, "storage/reference-damages/ref-07-hrv-tray-xuoc.jpg"),
                new ReferenceDamage("REF_08", "Đầu xe + Đèn pha phải", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: hông trước bên phải chụp đêm: góc cản trước nứt móp, mép tai xe cong; đèn pha còn sáng. Case thực tế MoMo — Mitsubishi Xpander 2024 (PJICO): va chạm với xe máy trong hẻm nhỏ buổi tối, móp đầu xe và vỡ đèn pha bên phải. Phí bảo hiểm 5.006.000đ/năm, bồi thường 13.200.000đ.",
                        13_200_000, "storage/reference-damages/ref-08-xpander-den-pha.jpg"),
                new ReferenceDamage("REF_09", "Toàn thân + Gương chiếu hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: tai xe trước và cửa trước bên trái trầy xước vệt trắng, móp nhẹ; gương trái gãy treo lủng lẳng. Case thực tế MoMo — Toyota Fortuner 2022 (PJICO): xe bị phá hoại khi đỗ qua đêm, trầy xước toàn bộ thân xe và vỡ gương chiếu hậu. Phí bảo hiểm 7.790.000đ/năm, bồi thường 22.500.000đ.",
                        22_500_000, "storage/reference-damages/ref-09-fortuner-toan-than.jpg"),
                new ReferenceDamage("REF_10", "Cua xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh hông trái: cửa trước và cửa sau dập nát, tôn rách nhăn nặng, hai cánh cửa biến dạng. Case thực tế MoMo — Toyota Camry 2023 (PJICO): va chạm với xe khác khi chuyển làn trên đường lớn, hư hỏng cửa xe. Phí bảo hiểm 18.200.000đ/năm, bồi thường 25.000.000đ.",
                        25_000_000, "storage/reference-damages/ref-10-camry-cua-xe.jpg"),
                new ReferenceDamage("REF_11", "Cản sau + Đèn hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: góc đuôi bên phải: góc cản sau trầy xước nứt, vệt đen trầy sơn; đèn hậu còn nguyên. Case thực tế MoMo — Honda CR-V 2023 (Bảo Việt): va chạm khi lùi xe trong bãi đỗ, hư hỏng cản sau và đèn hậu. Phí bảo hiểm 11.400.000đ/năm, bồi thường 28.000.000đ.",
                        28_000_000, "storage/reference-damages/ref-11-crv-can-sau.jpg"),
                new ReferenceDamage("REF_12", "Đầu xe (trầy xước, móp)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: góc trước bên trái: tai xe móp nhăn kèm vệt xước, đèn pha còn nguyên, mép capo gần đèn hơi cong. Case thực tế MoMo — VinFast VF5 2024 (Bảo Việt): va chạm với trụ bê tông trong bãi đỗ, trầy xước và móp đầu xe. Phí bảo hiểm 6.050.000đ/năm, bồi thường 8.500.000đ.",
                        8_500_000, "storage/reference-damages/ref-12-vf5-dau-xe.jpg"),
                new ReferenceDamage("REF_13", "Đầu xe + Thân xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh góc trước bên trái: góc cản trước và tai xe trái dập nứt nặng, đèn pha còn nguyên đang sáng, thanh ốp dọc bị cong. Case thực tế MoMo — VinFast VF9 2024 (Bảo Việt): va chạm mạnh với xe khác trên quốc lộ, hư hỏng phần đầu và thân xe. Phí bảo hiểm 18.600.000đ/năm, bồi thường 58.000.000đ.",
                        58_000_000, "storage/reference-damages/ref-13-vf9-dau-than.jpg"),
                new ReferenceDamage("REF_14", "Nắp capo", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh nắp capo: capo móp lượn sóng, có đá vụn trên capo; lưới tản nhiệt và đèn còn nguyên. Case thực tế MoMo — Toyota Innova 2021 (GIC): bị rơi vật từ trên cao khi đỗ xe, móp capo và trầy xước nhẹ. Phí bảo hiểm 7.400.000đ/năm, bồi thường 12.000.000đ.",
                        12_000_000, "storage/reference-damages/ref-14-innova-capo.jpg"),
                new ReferenceDamage("REF_15", "Thân xe (trầy xước nhẹ)", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: cận cảnh góc cản trước bên trái: vệt xước đen nhẹ trên góc cản và mép tai xe; đèn pha còn nguyên. Case thực tế MoMo — Mazda 2 2022 (DBV): bị trầy xước nhẹ khi đỗ xe trên vỉa hè, không xác định được bên gây ra. Phí bảo hiểm 5.094.000đ/năm, bồi thường 4.500.000đ.",
                        4_500_000, "storage/reference-damages/ref-15-mazda2-tray-nhe.jpg"),
                new ReferenceDamage("REF_16", "Cản trước (trầy xước, bong sơn)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh cản trước: ốp trên trầy móp, cản dưới màu đen trầy kèm dính sơn hồng; đèn pha còn nguyên. Case thực tế MoMo — VinFast VF3 2024 (DBV): cản trước trầy xước, bong sơn (ảnh thực tế; MoMo không ghi mô tả chi tiết). Phí bảo hiểm 3.300.000đ/năm, bồi thường 6.800.000đ.",
                        6_800_000, "storage/reference-damages/ref-16-vf3.jpg"),
                new ReferenceDamage("REF_17", "Thân xe (trầy xước)", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: cửa sau và hông sau bên phải: vệt xước đen dài kéo dọc, không thấy móp. Case thực tế MoMo — Kia Cerato 2022 (Liberty): bị trầy xước khi đỗ xe trong trung tâm thương mại do va quẹt với xe khác. Phí bảo hiểm 5.800.000đ/năm, bồi thường 6.800.000đ.",
                        6_800_000, "storage/reference-damages/ref-17-cerato-tray-xuoc.jpg"),
                new ReferenceDamage("REF_18", "Đầu xe (hư hỏng nghiêm trọng)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh góc trước bên trái: cản trước rách dập, mảnh vỡ rơi trên đường, vùng bánh trước hư nặng. Case thực tế MoMo — Ford Everest 2022 (Bảo Long): va chạm mạnh trên cao tốc với xe phía trước, hư hỏng phần đầu xe nghiêm trọng. Phí bảo hiểm 7.079.000đ/năm, bồi thường 75.000.000đ.",
                        75_000_000, "storage/reference-damages/ref-18-everest-dau-xe.jpg"),
                new ReferenceDamage("REF_05b", "Động cơ (thủy kích)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: xe trong nước ngập tới nửa bánh, nhìn từ góc trước bên phụ; vỏ ngoài nguyên vẹn, không thấy hư hại bên ngoài. Case thực tế MoMo — Kia Seltos 2024 (PVI): xe bị ngập nước khi qua đoạn đường ngập sau mưa lớn, hư hỏng động cơ. Phí bảo hiểm 7.110.000đ/năm, bồi thường 42.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        42_000_000, "storage/reference-damages/ref-05b-seltos-thuy-kich.jpg"),
                new ReferenceDamage("REF_05c", "Động cơ (thủy kích)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: xe trong nước ngập nhìn thẳng từ phía trước, nước tới nửa bánh; không thấy hư vỏ ngoài. Case thực tế MoMo — Kia Seltos 2024 (PVI): xe bị ngập nước khi qua đoạn đường ngập sau mưa lớn, hư hỏng động cơ. Phí bảo hiểm 7.110.000đ/năm, bồi thường 42.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        42_000_000, "storage/reference-damages/ref-05c-seltos-thuy-kich.jpg"),
                new ReferenceDamage("REF_06b", "Đuôi xe (cản sau)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc thấp đuôi xe: ốp dưới cản sau dập nát rách, mảnh vỡ rơi trên mặt đường; mép dưới nắp cốp móp. Case thực tế MoMo — Kia Carnival 2024 (PVI): va chạm khi lùi xe trong bãi đỗ đông, hư hỏng phần đuôi xe. Phí bảo hiểm 11.300.000đ/năm, bồi thường 32.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        32_000_000, "storage/reference-damages/ref-06b-carnival-duoi-xe.jpg"),
                new ReferenceDamage("REF_06c", "Đuôi xe (cản sau)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: toàn cảnh đuôi xe: nắp cốp dưới móp dập, cản sau dập ở phần dưới, hông sau bên phải móp; hai đèn hậu còn nguyên. Case thực tế MoMo — Kia Carnival 2024 (PVI): va chạm khi lùi xe trong bãi đỗ đông, hư hỏng phần đuôi xe. Phí bảo hiểm 11.300.000đ/năm, bồi thường 32.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        32_000_000, "storage/reference-damages/ref-06c-carnival-duoi-xe.jpg"),
                new ReferenceDamage("REF_07b", "Thân xe (trầy xước, móp nhẹ)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh góc trước bên trái: góc cản trước trầy xước nặng và móp, đèn pha còn nguyên (đang sáng). Case thực tế MoMo — Honda HR-V 2024 (PVI): va chạm nhẹ với xe máy trong hẻm nhỏ, trầy xước và móp nhẹ. Phí bảo hiểm 7.100.000đ/năm, bồi thường 14.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        14_000_000, "storage/reference-damages/ref-07b-hrv-tray-xuoc.jpg"),
                new ReferenceDamage("REF_07c", "Thân xe (trầy xước, móp nhẹ)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: góc cản trước, tai xe và hai cửa trái đều trầy xước, móp nhẹ dọc hông. Case thực tế MoMo — Honda HR-V 2024 (PVI): va chạm nhẹ với xe máy trong hẻm nhỏ, trầy xước và móp nhẹ. Phí bảo hiểm 7.100.000đ/năm, bồi thường 14.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        14_000_000, "storage/reference-damages/ref-07c-hrv-tray-xuoc.jpg"),
                new ReferenceDamage("REF_08b", "Đầu xe + Đèn pha phải", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc trước bên phải: mép capo bị đội lên móp, vỏ đèn pha nứt nhưng đèn còn sáng, cản trước rách nứt, vùng đèn gầm dập. Case thực tế MoMo — Mitsubishi Xpander 2024 (PJICO): va chạm với xe máy trong hẻm nhỏ buổi tối, móp đầu xe và vỡ đèn pha bên phải. Phí bảo hiểm 5.006.000đ/năm, bồi thường 13.200.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        13_200_000, "storage/reference-damages/ref-08b-xpander-den-pha.jpg"),
                new ReferenceDamage("REF_08c", "Đầu xe + Đèn pha phải", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh vùng đèn gầm: nhựa cản trước rách toác, đèn gầm lộ ra, sơn bong tróc. Case thực tế MoMo — Mitsubishi Xpander 2024 (PJICO): va chạm với xe máy trong hẻm nhỏ buổi tối, móp đầu xe và vỡ đèn pha bên phải. Phí bảo hiểm 5.006.000đ/năm, bồi thường 13.200.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        13_200_000, "storage/reference-damages/ref-08c-xpander-den-pha.jpg"),
                new ReferenceDamage("REF_09b", "Toàn thân + Gương chiếu hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: góc trước bên trái: gương trái gãy treo, tai xe trầy nhẹ; cản trước và đèn pha còn nguyên. Case thực tế MoMo — Toyota Fortuner 2022 (PJICO): xe bị phá hoại khi đỗ qua đêm, trầy xước toàn bộ thân xe và vỡ gương chiếu hậu. Phí bảo hiểm 7.790.000đ/năm, bồi thường 22.500.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        22_500_000, "storage/reference-damages/ref-09b-fortuner-toan-than.jpg"),
                new ReferenceDamage("REF_09c", "Toàn thân + Gương chiếu hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: gương trái gãy, tai xe và cửa trước trầy xước móp nhẹ. Case thực tế MoMo — Toyota Fortuner 2022 (PJICO): xe bị phá hoại khi đỗ qua đêm, trầy xước toàn bộ thân xe và vỡ gương chiếu hậu. Phí bảo hiểm 7.790.000đ/năm, bồi thường 22.500.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        22_500_000, "storage/reference-damages/ref-09c-fortuner-toan-than.jpg"),
                new ReferenceDamage("REF_10b", "Cua xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: vùng tai xe trước bên trái: phần lớn còn nguyên, chỉ trầy nhẹ gần vòm bánh; mép hư hại bắt đầu ở khe cửa. Case thực tế MoMo — Toyota Camry 2023 (PJICO): va chạm với xe khác khi chuyển làn trên đường lớn, hư hỏng cửa xe. Phí bảo hiểm 18.200.000đ/năm, bồi thường 25.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        25_000_000, "storage/reference-damages/ref-10b-camry-cua-xe.jpg"),
                new ReferenceDamage("REF_10c", "Cua xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh hông trái: hai cửa trái dập nát; tai xe trước và cản trước còn nguyên. Case thực tế MoMo — Toyota Camry 2023 (PJICO): va chạm với xe khác khi chuyển làn trên đường lớn, hư hỏng cửa xe. Phí bảo hiểm 18.200.000đ/năm, bồi thường 25.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        25_000_000, "storage/reference-damages/ref-10c-camry-cua-xe.jpg"),
                new ReferenceDamage("REF_11b", "Cản sau + Đèn hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh thấp đuôi xe: góc cản sau trầy xước, vùng đèn phản quang trầy; ống xả còn nguyên. Case thực tế MoMo — Honda CR-V 2023 (Bảo Việt): va chạm khi lùi xe trong bãi đỗ, hư hỏng cản sau và đèn hậu. Phí bảo hiểm 11.400.000đ/năm, bồi thường 28.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        28_000_000, "storage/reference-damages/ref-11b-crv-can-sau.jpg"),
                new ReferenceDamage("REF_11c", "Cản sau + Đèn hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh góc cản sau: sơn trầy lộ nhựa đen, nhựa nứt. Case thực tế MoMo — Honda CR-V 2023 (Bảo Việt): va chạm khi lùi xe trong bãi đỗ, hư hỏng cản sau và đèn hậu. Phí bảo hiểm 11.400.000đ/năm, bồi thường 28.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        28_000_000, "storage/reference-damages/ref-11c-crv-can-sau.jpg"),
                new ReferenceDamage("REF_12b", "Đầu xe (trầy xước, móp)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh đèn pha trái: đèn còn nguyên, tai xe quanh đèn nhăn móp, ốp trang trí cong. Case thực tế MoMo — VinFast VF5 2024 (Bảo Việt): va chạm với trụ bê tông trong bãi đỗ, trầy xước và móp đầu xe. Phí bảo hiểm 6.050.000đ/năm, bồi thường 8.500.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        8_500_000, "storage/reference-damages/ref-12b-vf5-dau-xe.jpg"),
                new ReferenceDamage("REF_12c", "Đầu xe (trầy xước, móp)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: tai xe trái nhăn móp; phần còn lại nguyên vẹn. Case thực tế MoMo — VinFast VF5 2024 (Bảo Việt): va chạm với trụ bê tông trong bãi đỗ, trầy xước và móp đầu xe. Phí bảo hiểm 6.050.000đ/năm, bồi thường 8.500.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        8_500_000, "storage/reference-damages/ref-12c-vf5-dau-xe.jpg"),
                new ReferenceDamage("REF_13b", "Đầu xe + Thân xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nhìn thẳng đầu xe: góc trái cản trước và tai xe dập nát; phần còn lại nguyên vẹn. Case thực tế MoMo — VinFast VF9 2024 (Bảo Việt): va chạm mạnh với xe khác trên quốc lộ, hư hỏng phần đầu và thân xe. Phí bảo hiểm 18.600.000đ/năm, bồi thường 58.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        58_000_000, "storage/reference-damages/ref-13b-vf9-dau-than.jpg"),
                new ReferenceDamage("REF_13c", "Đầu xe + Thân xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: hư hại tập trung ở góc cản + tai xe trái; cửa hông còn nguyên. Case thực tế MoMo — VinFast VF9 2024 (Bảo Việt): va chạm mạnh với xe khác trên quốc lộ, hư hỏng phần đầu và thân xe. Phí bảo hiểm 18.600.000đ/năm, bồi thường 58.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        58_000_000, "storage/reference-damages/ref-13c-vf9-dau-than.jpg"),
                new ReferenceDamage("REF_14b", "Nắp capo", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: capo nhìn từ góc trước trái: capo móp, đá và mảnh vụn nằm trên capo gần kính chắn gió (vật rơi); kính còn nguyên. Case thực tế MoMo — Toyota Innova 2021 (GIC): bị rơi vật từ trên cao khi đỗ xe, móp capo và trầy xước nhẹ. Phí bảo hiểm 7.400.000đ/năm, bồi thường 12.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        12_000_000, "storage/reference-damages/ref-14b-innova-capo.jpg"),
                new ReferenceDamage("REF_14c", "Nắp capo", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh đầu xe: capo móp kèm mảnh vụn; phần còn lại nguyên vẹn. Case thực tế MoMo — Toyota Innova 2021 (GIC): bị rơi vật từ trên cao khi đỗ xe, móp capo và trầy xước nhẹ. Phí bảo hiểm 7.400.000đ/năm, bồi thường 12.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        12_000_000, "storage/reference-damages/ref-14c-innova-capo.jpg"),
                new ReferenceDamage("REF_15b", "Thân xe (trầy xước nhẹ)", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: chỉ có vệt xước nhẹ ở góc cản trước. Case thực tế MoMo — Mazda 2 2022 (DBV): bị trầy xước nhẹ khi đỗ xe trên vỉa hè, không xác định được bên gây ra. Phí bảo hiểm 5.094.000đ/năm, bồi thường 4.500.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        4_500_000, "storage/reference-damages/ref-15b-mazda2-tray-nhe.jpg"),
                new ReferenceDamage("REF_15c", "Thân xe (trầy xước nhẹ)", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: cận cảnh góc cản trước: xước nhẹ trên cản và tai xe, không móp. Case thực tế MoMo — Mazda 2 2022 (DBV): bị trầy xước nhẹ khi đỗ xe trên vỉa hè, không xác định được bên gây ra. Phí bảo hiểm 5.094.000đ/năm, bồi thường 4.500.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        4_500_000, "storage/reference-damages/ref-15c-mazda2-tray-nhe.jpg"),
                new ReferenceDamage("REF_16b", "Cản trước (trầy xước, bong sơn)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh đầu xe: vết trầy ở giữa-trái cản trước, cả ốp trên và cản dưới. Case thực tế MoMo — VinFast VF3 2024 (DBV): cản trước trầy xước, bong sơn (ảnh thực tế; MoMo không ghi mô tả chi tiết). Phí bảo hiểm 3.300.000đ/năm, bồi thường 6.800.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-16b-vf3.jpg"),
                new ReferenceDamage("REF_16c", "Cản trước (trầy xước, bong sơn)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: chỉ trầy cản trước; phần còn lại nguyên vẹn. Case thực tế MoMo — VinFast VF3 2024 (DBV): cản trước trầy xước, bong sơn (ảnh thực tế; MoMo không ghi mô tả chi tiết). Phí bảo hiểm 3.300.000đ/năm, bồi thường 6.800.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-16c-vf3.jpg"),
                new ReferenceDamage("REF_17b", "Thân xe (trầy xước)", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: hông sau và góc cản sau bên phải: vệt xước đen; đèn hậu còn nguyên. Case thực tế MoMo — Kia Cerato 2022 (Liberty): bị trầy xước khi đỗ xe trong trung tâm thương mại do va quẹt với xe khác. Phí bảo hiểm 5.800.000đ/năm, bồi thường 6.800.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-17b-cerato-tray-xuoc.jpg"),
                new ReferenceDamage("REF_17c", "Thân xe (trầy xước)", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: toàn cảnh góc sau bên phải: vệt xước đen dọc cửa sau và hông sau. Case thực tế MoMo — Kia Cerato 2022 (Liberty): bị trầy xước khi đỗ xe trong trung tâm thương mại do va quẹt với xe khác. Phí bảo hiểm 5.800.000đ/năm, bồi thường 6.800.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-17c-cerato-tray-xuoc.jpg"),
                new ReferenceDamage("REF_18b", "Đầu xe (hư hỏng nghiêm trọng)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nhìn thẳng đầu xe: capo nhăn gập đội lên, vùng đèn pha trái vỡ nát; lưới tản nhiệt còn một phần. Case thực tế MoMo — Ford Everest 2022 (Bảo Long): va chạm mạnh trên cao tốc với xe phía trước, hư hỏng phần đầu xe nghiêm trọng. Phí bảo hiểm 7.079.000đ/năm, bồi thường 75.000.000đ. (Ảnh 2/3 của case này — cùng mức giá bồi thường.)",
                        75_000_000, "storage/reference-damages/ref-18b-everest-dau-xe.jpg"),
                new ReferenceDamage("REF_18c", "Đầu xe (hư hỏng nghiêm trọng)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: capo gập, góc trước trái vỡ nát, cản treo lủng lẳng, mảnh vỡ trên đường. Case thực tế MoMo — Ford Everest 2022 (Bảo Long): va chạm mạnh trên cao tốc với xe phía trước, hư hỏng phần đầu xe nghiêm trọng. Phí bảo hiểm 7.079.000đ/năm, bồi thường 75.000.000đ. (Ảnh 3/3 của case này — cùng mức giá bồi thường.)",
                        75_000_000, "storage/reference-damages/ref-18c-everest-dau-xe.jpg"),
                new ReferenceDamage("REF_19", "Thân xe (trầy xước nhiều vết)", 1, "Mức 1: Xước nhẹ",
                        "Ảnh này cho thấy: cận cảnh hông sau bên trái: vài vệt xước sơn mảnh trên tai xe sau gần nắp xăng; đèn hậu còn nguyên, chỉ xước sơn. Case thực tế Tuổi Trẻ (10/2026) - Mercedes-Benz GLC200: bị cào xước 7 vị trí trên thân xe (cửa, hông sau). Chi phí sửa chữa thực tế 8.200.000đ (chủ xe trả 2.000.000đ, bảo hiểm MIC + OPES trả 6.200.000đ); giám định thiệt hại 6.862.000đ. Báo giá hãng 127,6 triệu và yêu cầu bồi thường 470 triệu đã bị tòa bác - KHÔNG dùng 2 số đó. 7 vị trí ≈ 1,17 triệu/vị trí, khớp khoảng sơn dặm 1 chi tiết trong bảng giá tham chiếu.",
                        8_200_000, "storage/reference-damages/ref-19-merc-glc200-tray-xuoc.jpg"),
                new ReferenceDamage("REF_20", "Đầu xe + Đèn pha trái", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh góc trước bên trái: tai xe móp nhăn, mép vỏ đèn pha nứt, góc cản lệch hở khe. Case thực tế Dân trí + Facebook (chủ xe Ngô Minh Huyền, 29/04/2026) - VinFast VF 3 (năm sản xuất 2026, biển 30H-25185): va chạm liên hoàn 3 xe trên cầu vượt An Dương - Thanh Niên (Hà Nội) tối 17/04/2026, hư góc trước trái — vỡ đèn pha, móp tai xe, hở cản trước. Đề xuất sửa chữa gara Ô tô Điện Thăng Long: 7.086.905đ sau giảm giá chưa VAT (phụ tùng 5.174.339đ + sơn 1.400.000đ + nhân công 1.300.000đ), bảo hiểm chi trả 100%, chủ xe trả khấu trừ 540.000đ.",
                        7_086_905, "storage/reference-damages/ref-20-vf3-dau-xe-den-pha.jpg"),
                new ReferenceDamage("REF_21", "Cánh cửa", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: mép dưới cửa trước bên trái: góc dưới cửa móp nhăn gần ốp sườn; gương còn nguyên. Case thực tế Facebook (chủ xe Đặng Bảo Trâm) - Porsche Panamera trắng: móp lõm sâu + rách sơn ở mép dưới cửa trước bên phụ và tai xe sau hốc bánh trước. Báo giá chính hãng Prestige Sports Cars (thay + sơn cửa trước phải, tai xe, sửa cột A dưới, phụ tùng kèm theo) 238.250.692đ gồm VAT; chủ xe đang làm hồ sơ bảo hiểm Liberty. LƯU Ý: đây là giá hãng xe sang — case này CHỈ dùng để chuẩn mức độ hư hại, KHÔNG dùng làm giá theo bộ phận (giá bồi thường vẫn theo bảng giá xe phổ thông).",
                        238_250_692, "storage/reference-damages/ref-21-porsche-panamera-cua.jpg"),
                new ReferenceDamage("REF_22", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: ảnh hiện trường: góc trước bên trái xe kẹp dưới hông xe buýt, hư hại đầu xe bị che khuất phần lớn; hông và đuôi xe nguyên vẹn. Case thực tế Facebook - Audi A8 2023 (xanh rêu): va chạm với xe khách Vireak Buntham Express, hư góc trước trái (cản, đèn pha, tai xe). Ảnh hiện trường — vết hư bị che một phần bởi xe khách. Báo giá Audi HCM (CTy CP Liên Á Quốc Tế) ngày 23/06/2026: 428.068.800đ (riêng đèn pha 364.920.000đ). LƯU Ý: đây là giá hãng xe sang — case này CHỈ dùng để chuẩn mức độ hư hại, KHÔNG dùng làm giá theo bộ phận (giá bồi thường vẫn theo bảng giá xe phổ thông).",
                        428_068_800, "storage/reference-damages/ref-22-audi-a8-dau-xe.jpg"),
                new ReferenceDamage("REF_23", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: vùng bánh trước bên phải: ốp vè bánh bung mất, góc cản lệch, dính bùn đất. Case thực tế Facebook nhóm Hội VinFast VF3 (chủ xe Lý Mai Linh, 05/02/2025) - VinFast VF3 vàng biển 30L-40728: vỡ đầu xe góc trước phải, nổ túi khí lái — ốp cua lốp xé mất, đèn pha vỡ, cản trước rách treo lệch, lót hốc bánh rách, khe cửa/tai xe hở. Báo giá sơ bộ chính hãng VinFast 04/02/2025: 34.094.405đ gồm VAT (phụ tùng 26.021.922đ + công 5.530.000đ + VAT 2.542.483đ; đèn pha phải 2.100.000đ, túi khí 1.380.556đ, hộp điều khiển túi khí 3.447.222đ...). LƯU Ý: báo giá sơ bộ, CHƯA gồm chi phí sửa pin dự kiến ~7.000.000đ (dòng để trống trong báo giá).",
                        34_094_405, "storage/reference-damages/ref-23-vf3-vang-dau-xe.jpg"),
                new ReferenceDamage("REF_23b", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc trước bên phải rộng hơn: ốp vè bánh mất, cản tách hở, mép vùng đèn hư. Case thực tế Facebook nhóm Hội VinFast VF3 (chủ xe Lý Mai Linh, 05/02/2025) - VinFast VF3 vàng biển 30L-40728: vỡ đầu xe góc trước phải, nổ túi khí lái — ốp cua lốp xé mất, đèn pha vỡ, cản trước rách treo lệch, lót hốc bánh rách, khe cửa/tai xe hở. Báo giá sơ bộ chính hãng VinFast 04/02/2025: 34.094.405đ gồm VAT (phụ tùng 26.021.922đ + công 5.530.000đ + VAT 2.542.483đ; đèn pha phải 2.100.000đ, túi khí 1.380.556đ, hộp điều khiển túi khí 3.447.222đ...). LƯU Ý: báo giá sơ bộ, CHƯA gồm chi phí sửa pin dự kiến ~7.000.000đ (dòng để trống trong báo giá). (Ảnh 2/3 của case này - cùng mức giá báo giá.)",
                        34_094_405, "storage/reference-damages/ref-23b-vf3-vang-dau-xe.jpg"),
                new ReferenceDamage("REF_23c", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: mép sau cửa phải và vòm bánh sau: mép cửa cong gần bánh, ốp vè rách. Case thực tế Facebook nhóm Hội VinFast VF3 (chủ xe Lý Mai Linh, 05/02/2025) - VinFast VF3 vàng biển 30L-40728: vỡ đầu xe góc trước phải, nổ túi khí lái — ốp cua lốp xé mất, đèn pha vỡ, cản trước rách treo lệch, lót hốc bánh rách, khe cửa/tai xe hở. Báo giá sơ bộ chính hãng VinFast 04/02/2025: 34.094.405đ gồm VAT (phụ tùng 26.021.922đ + công 5.530.000đ + VAT 2.542.483đ; đèn pha phải 2.100.000đ, túi khí 1.380.556đ, hộp điều khiển túi khí 3.447.222đ...). LƯU Ý: báo giá sơ bộ, CHƯA gồm chi phí sửa pin dự kiến ~7.000.000đ (dòng để trống trong báo giá). (Ảnh 3/3 của case này - cùng mức giá báo giá.)",
                        34_094_405, "storage/reference-damages/ref-23c-vf3-vang-dau-xe.jpg"),
                new ReferenceDamage("REF_24", "Trần xe / Nóc xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: trần xe sập móp phía trước, kính chắn gió vỡ sập, capo móp, cột A cong; kính hông vỡ một phần. Case thực tế Thanh Niên (Hải Phòng, 29/03/2018) - Toyota RAV4 Limited: bị xe tải lật đè lên nóc — trần xe bẹp biến dạng, kính chắn gió vỡ nát, cột A cong, nắp capo móp, tai xe móp, mất gương, kính hông vỡ. Báo giá chính thức Toyota Hải Phòng 244.599.850đ gồm VAT (45 phụ tùng + 11 hạng mục sơn + 16 công việc thân xe), bên gây tai nạn đã nộp đủ tiền vào hãng ngày 23/04/2018. LƯU Ý: giá năm 2018 và là TỔNG cả vụ gồm kính/nội thất — case này dùng để chuẩn mức độ hư hại nặng (đặc biệt trần xe), KHÔNG chép nguyên tổng làm giá từng vết.",
                        244_599_850, "storage/reference-damages/ref-24-rav4-tran-xe.jpg"),
                new ReferenceDamage("REF_25", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: hông xe chụp đêm: toàn bộ nửa trước xe vỡ nát dập, trần phía trước sập, cửa trước dập; nửa sau còn nguyên. Case thực tế VBI + Thanh Niên (Đại lộ Thăng Long, 22/02/2022) - Kia Quoris đen va chạm xe container: đầu xe biến dạng hoàn toàn, nát đầu + cửa/hông trước phải (ảnh hiện trường ban đêm). Bảo hiểm VBI đã chi trả bồi thường tổn thất toàn bộ 1.479.500.000đ. LƯU Ý: đây là tiền bồi thường tổn thất TOÀN BỘ xe, không phải chi phí sửa từng bộ phận — case này CHỈ dùng để chuẩn mức độ hư hại nặng nhất (Mức 3).",
                        1_479_500_000, "storage/reference-damages/ref-25-quoris-dau-xe.jpg"),
                new ReferenceDamage("REF_26", "Toàn bộ xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: xe trên xe cứu hộ sau lũ cuốn: toàn thân dính bùn, đầu xe hư, kính vỡ/mất, xe hư hại toàn bộ (chụp xa, khó thấy chi tiết). Case thực tế VietnamNet (Lào Cai, 29/09/2025) - VinFast VF5 Plus biển 21C-109.49 bị lũ cuốn, tìm thấy phủ kín bùn, biến dạng gần hoàn toàn (ảnh cẩu xe lên sàn). Bảo hiểm MIC đã chấp thuận bồi thường tổn thất toàn bộ 468.000.000đ (460.000.000đ giá trị xe sau khấu hao + 8.000.000đ cẩu kéo). LƯU Ý: đây là giá trị xe thỏa thuận khi tổn thất TOÀN BỘ, không phải chi phí sửa từng bộ phận — case này CHỈ dùng để chuẩn mức độ hư hại nặng nhất (Mức 3).",
                        468_000_000, "storage/reference-damages/ref-26-vf5-lu-cuon.jpg"),
                new ReferenceDamage("REF_27", "Hông xe (tai + cửa + gương)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: góc trước bên trái: tai xe trước móp, cửa trước móp, gương trái vỡ mất vỏ; đèn pha còn nguyên. Case thực tế Gara Ô tô Mỹ Đình THC — Honda Brio: tai xe, 2 cánh cửa, hông xe và gương chiếu hậu bên lái bị dập/móp, khung xương vòng lốp bị chùn thủng. Báo giá chính thức của gara ngày 09/05/2020: 36.000.000đ trước thuế (tiền công 29.400.000đ + phụ tùng 6.600.000đ). Nguồn: otomydinhthc.com/phuc-hoi-xe-tai-nan-honda-brio",
                        36_000_000, "storage/reference-damages/ref-27-brio-hong-xe.jpg"),
                new ReferenceDamage("REF_27b", "Hông xe (tai + cửa + gương)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cửa sau và hông sau bên trái: móp lớn lõm sâu; tay nắm cửa còn nguyên. Case thực tế Gara Ô tô Mỹ Đình THC — Honda Brio: tai xe, 2 cánh cửa, hông xe và gương chiếu hậu bên lái bị dập/móp, khung xương vòng lốp bị chùn thủng. Báo giá chính thức của gara ngày 09/05/2020: 36.000.000đ trước thuế (tiền công 29.400.000đ + phụ tùng 6.600.000đ). Nguồn: otomydinhthc.com/phuc-hoi-xe-tai-nan-honda-brio",
                        36_000_000, "storage/reference-damages/ref-27b-brio-hong-xe.jpg"),
                new ReferenceDamage("REF_27c", "Hông xe (tai + cửa + gương)", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh vòm bánh sau: mép vè rách thủng, sơn rách. Case thực tế Gara Ô tô Mỹ Đình THC — Honda Brio: tai xe, 2 cánh cửa, hông xe và gương chiếu hậu bên lái bị dập/móp, khung xương vòng lốp bị chùn thủng. Báo giá chính thức của gara ngày 09/05/2020: 36.000.000đ trước thuế (tiền công 29.400.000đ + phụ tùng 6.600.000đ). Nguồn: otomydinhthc.com/phuc-hoi-xe-tai-nan-honda-brio",
                        36_000_000, "storage/reference-damages/ref-27c-brio-hong-xe.jpg"),
                new ReferenceDamage("REF_28", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nhìn thẳng đầu xe: toàn bộ đầu xe vỡ nát, capo mất/dập, khoang máy lộ, két nước cong, kính chắn gió nứt, cản trước vỡ nát. Case thực tế Gara Auto Hùng Tới (Nghệ An) — Toyota Fortuner trắng bị tai nạn nát toàn bộ phần đầu xe, kính chắn gió nứt vỡ, phải cẩu lên xe sàn. Báo giá in của CÔNG TY TNHH HÙNG TỜI tổng 322.340.000đ (gồm cả đại tu cơ khí/khung gầm, chưa xác minh đã thanh toán) — số tiền là tổng cả vụ đại tu, case này dùng chuẩn mức độ Mức 3. Nguồn: Facebook Gara Hùng Tời, bài 02/11/2026.",
                        322_340_000, "storage/reference-damages/ref-28-fortuner-nat-dau.jpg"),
                new ReferenceDamage("REF_28b", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: xe được cẩu lên xe cứu hộ ban đêm: đầu xe vỡ nát, hông xe dập. Case thực tế Gara Auto Hùng Tới (Nghệ An) — Toyota Fortuner trắng bị tai nạn nát toàn bộ phần đầu xe, kính chắn gió nứt vỡ, phải cẩu lên xe sàn. Báo giá in của CÔNG TY TNHH HÙNG TỜI tổng 322.340.000đ (gồm cả đại tu cơ khí/khung gầm, chưa xác minh đã thanh toán) — số tiền là tổng cả vụ đại tu, case này dùng chuẩn mức độ Mức 3. Nguồn: Facebook Gara Hùng Tời, bài 02/11/2026.",
                        322_340_000, "storage/reference-damages/ref-28b-fortuner-nat-dau.jpg"),
                new ReferenceDamage("REF_29", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: góc đuôi xe: nắp cốp móp, kính hậu vỡ mất; hai đèn hậu còn nguyên. Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29b", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh nắp cốp bên phải: vết móp gập trên nắp cốp; đèn hậu còn nguyên. Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29b-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29c", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh mép trên nắp cốp: nắp cốp móp, kính hậu mất, mô-tơ gạt mưa lộ ra. Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29c-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29d", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: nhìn thẳng đuôi xe: kính hậu mất, nắp cốp móp cả hai bên. Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29d-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29e", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh đuôi xe: nắp cốp móp, kính hậu mất; cản sau còn nguyên. Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29e-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_30", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc sau bên trái: hông sau và cửa sau dập nát, bánh sau đã tháo, cản sau rách treo, đèn hậu hư. Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30b", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh góc sau bên trái: hông sau dập nát, kính hậu mất, dải đèn hậu cong lệch. Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30b-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30c", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc sau bên trái từ trên cao: cửa sau dập, hông sau dập, kính hậu mất. Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30c-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30d", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: toàn cảnh hông trái: nửa trước nguyên vẹn, cửa sau và hông sau vỡ nát. Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30d-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30e", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh đèn hậu trái: đèn nứt lệch vị trí, tôn quanh đèn dập nát. Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30e-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30f", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nhìn thẳng đuôi xe: ốp dưới cản sau rách mất phía trái, nắp cốp móp. Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30f-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30g", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh vùng nắp xăng: hông sau dập nát quanh nắp xăng, nắp xăng lộ ra. Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30g-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_31", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nhìn thẳng đầu xe: ốp dưới cản trước rách bung treo xuống, vùng lưới tản nhiệt hư. Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31b", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh thấp đầu xe: ốp dưới cản trước tách rời treo lủng lẳng, két nước lộ ra. Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31b-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31c", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh đèn pha trái: mặt đèn nứt vỡ, cản trước trầy xước. Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31c-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31d", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: chi tiết cản đã tháo rời đặt trên nền xưởng: nhựa nứt trầy xước. Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31d-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31e", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh vùng lưới tản nhiệt/radar: hộp radar trước trầy xước, ốp trang trí hư. Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31e-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_32", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc sau bên trái: đuôi xe dập, cản sau đã tháo đặt dưới đất, nắp cốp cong đội lên, panel sau lộ ra. Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32b", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nhìn thẳng đuôi xe: nắp cốp dập, cản sau đặt dưới đất phía trước, đèn hậu lệch vị trí. Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32b-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32c", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh đèn hậu trái: mặt đèn nứt vỡ, tôn phía sau đèn dập. Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32c-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32d", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: đuôi xe mở cốp: panel sau và khung sau dập, cản sau đặt dưới đất. Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32d-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32e", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh đèn hậu phải: mặt đèn nứt, mép nắp cốp cong. Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32e-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_33", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: góc trước bên trái: tai xe trước móp, cửa trước móp; đèn pha còn nguyên. Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33b", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh hông trái: tai xe và cửa trước móp; cửa sau nhẹ. Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33b-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33c", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh cửa trước: vết móp sâu gập tôn trên cửa; tay nắm còn nguyên. Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33c-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33d", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh đèn pha: đèn còn nguyên, tai xe quanh đèn nhăn móp. Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33d-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33e", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh thấp góc trước bên trái: tai xe nhăn móp, góc cản trước móp. Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33e-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_34", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc trước bên trái: đèn pha trái vỡ, tai xe rách, cản trước nứt, mép capo cong. Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34b", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh góc trước bên trái: đèn pha dập nát, cản trước tách nứt, lòng vè rách. Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34b-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34c", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh đèn pha và capo: capo gập, đèn pha dập, chi tiết bên trong lộ ra. Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34c-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34d", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh: đèn pha dập nát, cản trước nứt toác. Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34d-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34e", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: toàn cảnh góc trước bên trái: đèn pha trái vỡ, tai xe rách, cản nứt. Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34e-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_35", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: toàn cảnh hông trái: cửa trước và cửa sau móp kèm trầy sơn vệt trắng. Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35b", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh cửa trước: móp lõm kèm vệt trầy sơn trắng. Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35b-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35c", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: cận cảnh cửa sau: trầy xước và móp nhẹ. Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35c-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35d", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: góc trước bên trái: hai cửa trái móp trầy; đầu xe nguyên vẹn. Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35d-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35e", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Ảnh này cho thấy: hông sau bên trái: trầy nhẹ trên hông sau và ốp vè bánh; đèn hậu còn nguyên. Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35e-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_36", "Đầu xe + Nắp capo + Đèn pha", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nhìn thẳng đầu xe: nắp capo gập cong vênh dựng lên, cản trước rách vỡ phía bên phụ, đèn pha bên phụ lệch hở. Case thực tế Garage Quang Đức — MG ZS bị tai nạn va chạm nặng phần đầu, vỡ máy: rách cản trước + lưới gió, biến dạng tai xe hai bên, xương tăng cứng + sắt xi, nắp capo + bản lề, rách giàn nóng/két nước/két dầu số, cụm đèn pha hai bên, túi khí bung. Chi phí gara công bố ~gần 80.000.000đ, sửa 15 ngày (xe có bảo hiểm thân vỏ, gara hỗ trợ giảm chi phí chủ xe phải trả) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-mg-zs-bi-tai-nan-va-cham-nang-phan-dau-vo-may",
                        80_000_000, "storage/reference-damages/ref-36-mg-zs-nat-dau.jpg"),
                new ReferenceDamage("REF_36b", "Đầu xe + Nắp capo + Đèn pha", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc 3/4 đầu xe bên phụ: capo gập, cản trước rách nứt sâu, đèn pha bên phụ xô lệch, tai xe bên phụ biến dạng. Case thực tế Garage Quang Đức — MG ZS bị tai nạn va chạm nặng phần đầu, vỡ máy: rách cản trước + lưới gió, biến dạng tai xe hai bên, xương tăng cứng + sắt xi, nắp capo + bản lề, rách giàn nóng/két nước/két dầu số, cụm đèn pha hai bên, túi khí bung. Chi phí gara công bố ~gần 80.000.000đ, sửa 15 ngày (xe có bảo hiểm thân vỏ, gara hỗ trợ giảm chi phí chủ xe phải trả) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-mg-zs-bi-tai-nan-va-cham-nang-phan-dau-vo-may",
                        80_000_000, "storage/reference-damages/ref-36b-mg-zs-nat-dau.jpg"),
                new ReferenceDamage("REF_36c", "Đầu xe + Nắp capo + Đèn pha", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: cận cảnh góc đầu bên phụ: capo gập cong, đèn pha còn mặt kính nhưng xô lệch khỏi vị trí, tai xe rách gập, khoang máy lộ. Case thực tế Garage Quang Đức — MG ZS bị tai nạn va chạm nặng phần đầu, vỡ máy: rách cản trước + lưới gió, biến dạng tai xe hai bên, xương tăng cứng + sắt xi, nắp capo + bản lề, rách giàn nóng/két nước/két dầu số, cụm đèn pha hai bên, túi khí bung. Chi phí gara công bố ~gần 80.000.000đ, sửa 15 ngày (xe có bảo hiểm thân vỏ, gara hỗ trợ giảm chi phí chủ xe phải trả) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-mg-zs-bi-tai-nan-va-cham-nang-phan-dau-vo-may",
                        80_000_000, "storage/reference-damages/ref-36c-mg-zs-nat-dau.jpg"),
                new ReferenceDamage("REF_36d", "Đầu xe + Nắp capo + Đèn pha", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: toàn cảnh hông bên lái: phần đầu dập (capo dựng cong, cản trước rách), thân xe phía sau còn nguyên. Case thực tế Garage Quang Đức — MG ZS bị tai nạn va chạm nặng phần đầu, vỡ máy: rách cản trước + lưới gió, biến dạng tai xe hai bên, xương tăng cứng + sắt xi, nắp capo + bản lề, rách giàn nóng/két nước/két dầu số, cụm đèn pha hai bên, túi khí bung. Chi phí gara công bố ~gần 80.000.000đ, sửa 15 ngày (xe có bảo hiểm thân vỏ, gara hỗ trợ giảm chi phí chủ xe phải trả) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-mg-zs-bi-tai-nan-va-cham-nang-phan-dau-vo-may",
                        80_000_000, "storage/reference-damages/ref-36d-mg-zs-nat-dau.jpg"),
                new ReferenceDamage("REF_36e", "Đầu xe + Nắp capo + Đèn pha", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: nội thất: túi khí vô lăng và túi khí bên phụ đã bung, mặt taplo vỡ. Case thực tế Garage Quang Đức — MG ZS bị tai nạn va chạm nặng phần đầu, vỡ máy: rách cản trước + lưới gió, biến dạng tai xe hai bên, xương tăng cứng + sắt xi, nắp capo + bản lề, rách giàn nóng/két nước/két dầu số, cụm đèn pha hai bên, túi khí bung. Chi phí gara công bố ~gần 80.000.000đ, sửa 15 ngày (xe có bảo hiểm thân vỏ, gara hỗ trợ giảm chi phí chủ xe phải trả) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-mg-zs-bi-tai-nan-va-cham-nang-phan-dau-vo-may",
                        80_000_000, "storage/reference-damages/ref-36e-mg-zs-nat-dau.jpg"),
                new ReferenceDamage("REF_37", "Cánh cửa", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: hông bên lái tại hiện trường: cửa trước bên lái gãy gập về phía trước, tapi cửa bung lộ khung trong, xe máy nằm đổ cạnh xe. Case thực tế — Mercedes-Benz S400 (2017) bị xe máy tông gãy gập cửa trước bên lái tại Phổ Yên, Thái Nguyên ngày 28/9/2022, tapi cửa bung ra. Hóa đơn đại lý chính hãng Vietnam Star Hà Nội: thay cửa trước trái + tapi + khóa + gioăng tổng 260.234.360đ gồm thuế (240.419.000đ chưa thuế) — giá hãng xe sang, case này dùng chuẩn mức độ Mức 3, không dùng làm giá tham chiếu xe phổ thông. Nguồn: thanhnienviet.vn (bài 18/7/2024) kèm ảnh hóa đơn Vietnam Star.",
                        260_234_360, "storage/reference-damages/ref-37-s400-gay-cua.jpg"),
                new ReferenceDamage("REF_37b", "Cánh cửa", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Ảnh này cho thấy: góc sau bên lái: cửa trước bên lái gãy gập, tapi cửa đã tháo rời, thân xe còn lại nguyên vẹn. Case thực tế — Mercedes-Benz S400 (2017) bị xe máy tông gãy gập cửa trước bên lái tại Phổ Yên, Thái Nguyên ngày 28/9/2022, tapi cửa bung ra. Hóa đơn đại lý chính hãng Vietnam Star Hà Nội: thay cửa trước trái + tapi + khóa + gioăng tổng 260.234.360đ gồm thuế (240.419.000đ chưa thuế) — giá hãng xe sang, case này dùng chuẩn mức độ Mức 3, không dùng làm giá tham chiếu xe phổ thông. Nguồn: thanhnienviet.vn (bài 18/7/2024) kèm ảnh hóa đơn Vietnam Star.",
                        260_234_360, "storage/reference-damages/ref-37b-s400-gay-cua.jpg")
        );

        int seeded = 0;
        for (ReferenceDamage ref : seeds) {
            Path imagePath = Paths.get(ref.getImagePath());
            if (Files.exists(imagePath)) {
                repository.save(ref);
                seeded++;
            } else {
                log.warn("Bo qua seed {}: khong tim thay file anh {}", ref.getReferenceId(), ref.getImagePath());
            }
        }
        log.info("Da seed {} anh mau vao Kho anh du tru.", seeded);
    }
}
