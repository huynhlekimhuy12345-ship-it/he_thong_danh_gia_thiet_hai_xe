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
    }

    private void seedInitialReferences() {
        List<ReferenceDamage> seeds = List.of(
                new ReferenceDamage("REF_01", "Cản trước", 1, "Mức 1: Xước nhẹ",
                        "Vết xước dài nhẹ trên lớp sơn cản trước, không móp, không vỡ. Chỉ cần sơn lại cục bộ.",
                        1_500_000, "storage/reference-damages/ref-01-bumper-scratch.jpg"),
                new ReferenceDamage("REF_02", "Cửa sau bên phụ", 2, "Mức 2: Móp vừa",
                        "Cửa sau bên phụ móp vào trong một vùng lớn, sơn còn nguyên vẹn. Cần nắn kéo + sơn lại.",
                        4_500_000, "storage/reference-damages/ref-02-door-dent.jpg"),
                new ReferenceDamage("REF_03", "Đèn pha trái", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Đèn pha trái vỡ nát hoàn toàn, kính vỡ vụn, vỏ đèn rách. Bắt buộc thay mới cụm đèn.",
                        3_800_000, "storage/reference-damages/ref-03-headlight-broken.jpg"),
                new ReferenceDamage("REF_04", "Nắp capo", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Nắp capo bị dập nát, biến dạng nặng sau va chạm mạnh phía trước. Thay mới nắp capo + kiểm tra khung gầm.",
                        12_000_000, "storage/reference-damages/ref-04-hood-crushed.jpg"),
                // --- 14 case thuc te MoMo (nguon: momo.vn/bao-hiem-o-to/than-vo) ---
                // Luu y: "phi boi thuong" la TONG tien ca vu (toan bo thiet hai cua vu do),
                // gan cho vung hu hai chinh, khong phai bang gia theo tung mon.
                new ReferenceDamage("REF_05", "Động cơ (thủy kích)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Kia Seltos 2024 (PVI): xe bị ngập nước khi qua đoạn đường ngập sau mưa lớn, hư hỏng động cơ. Phí bảo hiểm 7.110.000đ/năm, bồi thường 42.000.000đ.",
                        42_000_000, "storage/reference-damages/ref-05-seltos-thuy-kich.jpg"),
                new ReferenceDamage("REF_06", "Đuôi xe (cản sau)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Kia Carnival 2024 (PVI): va chạm khi lùi xe trong bãi đỗ đông, hư hỏng phần đuôi xe. Phí bảo hiểm 11.300.000đ/năm, bồi thường 32.000.000đ.",
                        32_000_000, "storage/reference-damages/ref-06-carnival-duoi-xe.jpg"),
                new ReferenceDamage("REF_07", "Thân xe (trầy xước, móp nhẹ)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Honda HR-V 2024 (PVI): va chạm nhẹ với xe máy trong hẻm nhỏ, trầy xước và móp nhẹ. Phí bảo hiểm 7.100.000đ/năm, bồi thường 14.000.000đ.",
                        14_000_000, "storage/reference-damages/ref-07-hrv-tray-xuoc.jpg"),
                new ReferenceDamage("REF_08", "Đầu xe + Đèn pha phải", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Mitsubishi Xpander 2024 (PJICO): va chạm với xe máy trong hẻm nhỏ buổi tối, móp đầu xe và vỡ đèn pha bên phải. Phí bảo hiểm 5.006.000đ/năm, bồi thường 13.200.000đ.",
                        13_200_000, "storage/reference-damages/ref-08-xpander-den-pha.jpg"),
                new ReferenceDamage("REF_09", "Toàn thân + Gương chiếu hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Fortuner 2022 (PJICO): xe bị phá hoại khi đỗ qua đêm, trầy xước toàn bộ thân xe và vỡ gương chiếu hậu. Phí bảo hiểm 7.790.000đ/năm, bồi thường 22.500.000đ.",
                        22_500_000, "storage/reference-damages/ref-09-fortuner-toan-than.jpg"),
                new ReferenceDamage("REF_10", "Cua xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Camry 2023 (PJICO): va chạm với xe khác khi chuyển làn trên đường lớn, hư hỏng cửa xe. Phí bảo hiểm 18.200.000đ/năm, bồi thường 25.000.000đ.",
                        25_000_000, "storage/reference-damages/ref-10-camry-cua-xe.jpg"),
                new ReferenceDamage("REF_11", "Cản sau + Đèn hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Honda CR-V 2023 (Bảo Việt): va chạm khi lùi xe trong bãi đỗ, hư hỏng cản sau và đèn hậu. Phí bảo hiểm 11.400.000đ/năm, bồi thường 28.000.000đ.",
                        28_000_000, "storage/reference-damages/ref-11-crv-can-sau.jpg"),
                new ReferenceDamage("REF_12", "Đầu xe (trầy xước, móp)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - VinFast VF5 2024 (Bảo Việt): va chạm với trụ bê tông trong bãi đỗ, trầy xước và móp đầu xe. Phí bảo hiểm 6.050.000đ/năm, bồi thường 8.500.000đ.",
                        8_500_000, "storage/reference-damages/ref-12-vf5-dau-xe.jpg"),
                new ReferenceDamage("REF_13", "Đầu xe + Thân xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - VinFast VF9 2024 (Bảo Việt): va chạm mạnh với xe khác trên quốc lộ, hư hỏng phần đầu và thân xe. Phí bảo hiểm 18.600.000đ/năm, bồi thường 58.000.000đ.",
                        58_000_000, "storage/reference-damages/ref-13-vf9-dau-than.jpg"),
                new ReferenceDamage("REF_14", "Nắp capo", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Innova 2021 (GIC): bị rơi vật từ trên cao khi đỗ xe, móp capo và trầy xước nhẹ. Phí bảo hiểm 7.400.000đ/năm, bồi thường 12.000.000đ.",
                        12_000_000, "storage/reference-damages/ref-14-innova-capo.jpg"),
                new ReferenceDamage("REF_15", "Thân xe (trầy xước nhẹ)", 1, "Mức 1: Xước nhẹ",
                        "Case thực tế MoMo - Mazda 2 2022 (DBV): bị trầy xước nhẹ khi đỗ xe trên vỉa hè, không xác định được bên gây ra. Phí bảo hiểm 5.094.000đ/năm, bồi thường 4.500.000đ.",
                        4_500_000, "storage/reference-damages/ref-15-mazda2-tray-nhe.jpg"),
                new ReferenceDamage("REF_16", "Cản trước (trầy xước, bong sơn)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - VinFast VF3 2024 (DBV): cản trước trầy xước, bong sơn (ảnh thực tế; MoMo không ghi mô tả chi tiết). Phí bảo hiểm 3.300.000đ/năm, bồi thường 6.800.000đ.",
                        6_800_000, "storage/reference-damages/ref-16-vf3.jpg"),
                new ReferenceDamage("REF_17", "Thân xe (trầy xước)", 1, "Mức 1: Xước nhẹ",
                        "Case thực tế MoMo - Kia Cerato 2022 (Liberty): bị trầy xước khi đỗ xe trong trung tâm thương mại do va quẹt với xe khác. Phí bảo hiểm 5.800.000đ/năm, bồi thường 6.800.000đ.",
                        6_800_000, "storage/reference-damages/ref-17-cerato-tray-xuoc.jpg"),
                new ReferenceDamage("REF_18", "Đầu xe (hư hỏng nghiêm trọng)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Ford Everest 2022 (Bảo Long): va chạm mạnh trên cao tốc với xe phía trước, hư hỏng phần đầu xe nghiêm trọng. Phí bảo hiểm 7.079.000đ/năm, bồi thường 75.000.000đ.",
                        75_000_000, "storage/reference-damages/ref-18-everest-dau-xe.jpg"),
                new ReferenceDamage("REF_05b", "Động cơ (thủy kích)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Kia Seltos 2024 (PVI): xe bị ngập nước khi qua đoạn đường ngập sau mưa lớn, hư hỏng động cơ. Phí bảo hiểm 7.110.000đ/năm, bồi thường 42.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        42_000_000, "storage/reference-damages/ref-05b-seltos-thuy-kich.jpg"),
                new ReferenceDamage("REF_05c", "Động cơ (thủy kích)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Kia Seltos 2024 (PVI): xe bị ngập nước khi qua đoạn đường ngập sau mưa lớn, hư hỏng động cơ. Phí bảo hiểm 7.110.000đ/năm, bồi thường 42.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        42_000_000, "storage/reference-damages/ref-05c-seltos-thuy-kich.jpg"),
                new ReferenceDamage("REF_06b", "Đuôi xe (cản sau)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Kia Carnival 2024 (PVI): va chạm khi lùi xe trong bãi đỗ đông, hư hỏng phần đuôi xe. Phí bảo hiểm 11.300.000đ/năm, bồi thường 32.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        32_000_000, "storage/reference-damages/ref-06b-carnival-duoi-xe.jpg"),
                new ReferenceDamage("REF_06c", "Đuôi xe (cản sau)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Kia Carnival 2024 (PVI): va chạm khi lùi xe trong bãi đỗ đông, hư hỏng phần đuôi xe. Phí bảo hiểm 11.300.000đ/năm, bồi thường 32.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        32_000_000, "storage/reference-damages/ref-06c-carnival-duoi-xe.jpg"),
                new ReferenceDamage("REF_07b", "Thân xe (trầy xước, móp nhẹ)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Honda HR-V 2024 (PVI): va chạm nhẹ với xe máy trong hẻm nhỏ, trầy xước và móp nhẹ. Phí bảo hiểm 7.100.000đ/năm, bồi thường 14.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        14_000_000, "storage/reference-damages/ref-07b-hrv-tray-xuoc.jpg"),
                new ReferenceDamage("REF_07c", "Thân xe (trầy xước, móp nhẹ)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Honda HR-V 2024 (PVI): va chạm nhẹ với xe máy trong hẻm nhỏ, trầy xước và móp nhẹ. Phí bảo hiểm 7.100.000đ/năm, bồi thường 14.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        14_000_000, "storage/reference-damages/ref-07c-hrv-tray-xuoc.jpg"),
                new ReferenceDamage("REF_08b", "Đầu xe + Đèn pha phải", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Mitsubishi Xpander 2024 (PJICO): va chạm với xe máy trong hẻm nhỏ buổi tối, móp đầu xe và vỡ đèn pha bên phải. Phí bảo hiểm 5.006.000đ/năm, bồi thường 13.200.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        13_200_000, "storage/reference-damages/ref-08b-xpander-den-pha.jpg"),
                new ReferenceDamage("REF_08c", "Đầu xe + Đèn pha phải", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Mitsubishi Xpander 2024 (PJICO): va chạm với xe máy trong hẻm nhỏ buổi tối, móp đầu xe và vỡ đèn pha bên phải. Phí bảo hiểm 5.006.000đ/năm, bồi thường 13.200.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        13_200_000, "storage/reference-damages/ref-08c-xpander-den-pha.jpg"),
                new ReferenceDamage("REF_09b", "Toàn thân + Gương chiếu hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Fortuner 2022 (PJICO): xe bị phá hoại khi đỗ qua đêm, trầy xước toàn bộ thân xe và vỡ gương chiếu hậu. Phí bảo hiểm 7.790.000đ/năm, bồi thường 22.500.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        22_500_000, "storage/reference-damages/ref-09b-fortuner-toan-than.jpg"),
                new ReferenceDamage("REF_09c", "Toàn thân + Gương chiếu hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Fortuner 2022 (PJICO): xe bị phá hoại khi đỗ qua đêm, trầy xước toàn bộ thân xe và vỡ gương chiếu hậu. Phí bảo hiểm 7.790.000đ/năm, bồi thường 22.500.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        22_500_000, "storage/reference-damages/ref-09c-fortuner-toan-than.jpg"),
                new ReferenceDamage("REF_10b", "Cua xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Camry 2023 (PJICO): va chạm với xe khác khi chuyển làn trên đường lớn, hư hỏng cửa xe. Phí bảo hiểm 18.200.000đ/năm, bồi thường 25.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        25_000_000, "storage/reference-damages/ref-10b-camry-cua-xe.jpg"),
                new ReferenceDamage("REF_10c", "Cua xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Camry 2023 (PJICO): va chạm với xe khác khi chuyển làn trên đường lớn, hư hỏng cửa xe. Phí bảo hiểm 18.200.000đ/năm, bồi thường 25.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        25_000_000, "storage/reference-damages/ref-10c-camry-cua-xe.jpg"),
                new ReferenceDamage("REF_11b", "Cản sau + Đèn hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Honda CR-V 2023 (Bảo Việt): va chạm khi lùi xe trong bãi đỗ, hư hỏng cản sau và đèn hậu. Phí bảo hiểm 11.400.000đ/năm, bồi thường 28.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        28_000_000, "storage/reference-damages/ref-11b-crv-can-sau.jpg"),
                new ReferenceDamage("REF_11c", "Cản sau + Đèn hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Honda CR-V 2023 (Bảo Việt): va chạm khi lùi xe trong bãi đỗ, hư hỏng cản sau và đèn hậu. Phí bảo hiểm 11.400.000đ/năm, bồi thường 28.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        28_000_000, "storage/reference-damages/ref-11c-crv-can-sau.jpg"),
                new ReferenceDamage("REF_12b", "Đầu xe (trầy xước, móp)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - VinFast VF5 2024 (Bảo Việt): va chạm với trụ bê tông trong bãi đỗ, trầy xước và móp đầu xe. Phí bảo hiểm 6.050.000đ/năm, bồi thường 8.500.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        8_500_000, "storage/reference-damages/ref-12b-vf5-dau-xe.jpg"),
                new ReferenceDamage("REF_12c", "Đầu xe (trầy xước, móp)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - VinFast VF5 2024 (Bảo Việt): va chạm với trụ bê tông trong bãi đỗ, trầy xước và móp đầu xe. Phí bảo hiểm 6.050.000đ/năm, bồi thường 8.500.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        8_500_000, "storage/reference-damages/ref-12c-vf5-dau-xe.jpg"),
                new ReferenceDamage("REF_13b", "Đầu xe + Thân xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - VinFast VF9 2024 (Bảo Việt): va chạm mạnh với xe khác trên quốc lộ, hư hỏng phần đầu và thân xe. Phí bảo hiểm 18.600.000đ/năm, bồi thường 58.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        58_000_000, "storage/reference-damages/ref-13b-vf9-dau-than.jpg"),
                new ReferenceDamage("REF_13c", "Đầu xe + Thân xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - VinFast VF9 2024 (Bảo Việt): va chạm mạnh với xe khác trên quốc lộ, hư hỏng phần đầu và thân xe. Phí bảo hiểm 18.600.000đ/năm, bồi thường 58.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        58_000_000, "storage/reference-damages/ref-13c-vf9-dau-than.jpg"),
                new ReferenceDamage("REF_14b", "Nắp capo", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Innova 2021 (GIC): bị rơi vật từ trên cao khi đỗ xe, móp capo và trầy xước nhẹ. Phí bảo hiểm 7.400.000đ/năm, bồi thường 12.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        12_000_000, "storage/reference-damages/ref-14b-innova-capo.jpg"),
                new ReferenceDamage("REF_14c", "Nắp capo", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - Toyota Innova 2021 (GIC): bị rơi vật từ trên cao khi đỗ xe, móp capo và trầy xước nhẹ. Phí bảo hiểm 7.400.000đ/năm, bồi thường 12.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        12_000_000, "storage/reference-damages/ref-14c-innova-capo.jpg"),
                new ReferenceDamage("REF_15b", "Thân xe (trầy xước nhẹ)", 1, "Mức 1: Xước nhẹ",
                        "Case thực tế MoMo - Mazda 2 2022 (DBV): bị trầy xước nhẹ khi đỗ xe trên vỉa hè, không xác định được bên gây ra. Phí bảo hiểm 5.094.000đ/năm, bồi thường 4.500.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        4_500_000, "storage/reference-damages/ref-15b-mazda2-tray-nhe.jpg"),
                new ReferenceDamage("REF_15c", "Thân xe (trầy xước nhẹ)", 1, "Mức 1: Xước nhẹ",
                        "Case thực tế MoMo - Mazda 2 2022 (DBV): bị trầy xước nhẹ khi đỗ xe trên vỉa hè, không xác định được bên gây ra. Phí bảo hiểm 5.094.000đ/năm, bồi thường 4.500.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        4_500_000, "storage/reference-damages/ref-15c-mazda2-tray-nhe.jpg"),
                new ReferenceDamage("REF_16b", "Cản trước (trầy xước, bong sơn)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - VinFast VF3 2024 (DBV): cản trước trầy xước, bong sơn (ảnh thực tế; MoMo không ghi mô tả chi tiết). Phí bảo hiểm 3.300.000đ/năm, bồi thường 6.800.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-16b-vf3.jpg"),
                new ReferenceDamage("REF_16c", "Cản trước (trầy xước, bong sơn)", 2, "Mức 2: Móp vừa",
                        "Case thực tế MoMo - VinFast VF3 2024 (DBV): cản trước trầy xước, bong sơn (ảnh thực tế; MoMo không ghi mô tả chi tiết). Phí bảo hiểm 3.300.000đ/năm, bồi thường 6.800.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-16c-vf3.jpg"),
                new ReferenceDamage("REF_17b", "Thân xe (trầy xước)", 1, "Mức 1: Xước nhẹ",
                        "Case thực tế MoMo - Kia Cerato 2022 (Liberty): bị trầy xước khi đỗ xe trong trung tâm thương mại do va quẹt với xe khác. Phí bảo hiểm 5.800.000đ/năm, bồi thường 6.800.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-17b-cerato-tray-xuoc.jpg"),
                new ReferenceDamage("REF_17c", "Thân xe (trầy xước)", 1, "Mức 1: Xước nhẹ",
                        "Case thực tế MoMo - Kia Cerato 2022 (Liberty): bị trầy xước khi đỗ xe trong trung tâm thương mại do va quẹt với xe khác. Phí bảo hiểm 5.800.000đ/năm, bồi thường 6.800.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        6_800_000, "storage/reference-damages/ref-17c-cerato-tray-xuoc.jpg"),
                new ReferenceDamage("REF_18b", "Đầu xe (hư hỏng nghiêm trọng)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Ford Everest 2022 (Bảo Long): va chạm mạnh trên cao tốc với xe phía trước, hư hỏng phần đầu xe nghiêm trọng. Phí bảo hiểm 7.079.000đ/năm, bồi thường 75.000.000đ. (Ảnh 2/3 của case này - cùng mức giá bồi thường.)",
                        75_000_000, "storage/reference-damages/ref-18b-everest-dau-xe.jpg"),
                new ReferenceDamage("REF_18c", "Đầu xe (hư hỏng nghiêm trọng)", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế MoMo - Ford Everest 2022 (Bảo Long): va chạm mạnh trên cao tốc với xe phía trước, hư hỏng phần đầu xe nghiêm trọng. Phí bảo hiểm 7.079.000đ/năm, bồi thường 75.000.000đ. (Ảnh 3/3 của case này - cùng mức giá bồi thường.)",
                        75_000_000, "storage/reference-damages/ref-18c-everest-dau-xe.jpg"),
                new ReferenceDamage("REF_19", "Thân xe (trầy xước nhiều vết)", 1, "Mức 1: Xước nhẹ",
                        "Case thực tế Tuổi Trẻ (10/2026) - Mercedes-Benz GLC200: bị cào xước 7 vị trí trên thân xe (cửa, hông sau). Chi phí sửa chữa thực tế 8.200.000đ (chủ xe trả 2.000.000đ, bảo hiểm MIC + OPES trả 6.200.000đ); giám định thiệt hại 6.862.000đ. Báo giá hãng 127,6 triệu và yêu cầu bồi thường 470 triệu đã bị tòa bác - KHÔNG dùng 2 số đó. 7 vị trí ~ 1,17 triệu/vị trí, khớp khoảng sơn dặm 1 chi tiết trong bảng giá tham chiếu.",
                        8_200_000, "storage/reference-damages/ref-19-merc-glc200-tray-xuoc.jpg"),
                new ReferenceDamage("REF_20", "Đầu xe + Đèn pha trái", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Dân trí + Facebook (chủ xe Ngô Minh Huyền, 29/04/2026) - VinFast VF 3 (năm sản xuất 2026, biển 30H-25185): va chạm liên hoàn 3 xe trên cầu vượt An Dương - Thanh Niên (Hà Nội) tối 17/04/2026, hư góc trước trái — vỡ đèn pha, móp tai xe, hở cản trước. Đề xuất sửa chữa gara Ô tô Điện Thăng Long: 7.086.905đ sau giảm giá chưa VAT (phụ tùng 5.174.339đ + sơn 1.400.000đ + nhân công 1.300.000đ), bảo hiểm chi trả 100%, chủ xe trả khấu trừ 540.000đ.",
                        7_086_905, "storage/reference-damages/ref-20-vf3-dau-xe-den-pha.jpg"),
                new ReferenceDamage("REF_21", "Cánh cửa", 2, "Mức 2: Móp vừa",
                        "Case thực tế Facebook (chủ xe Đặng Bảo Trâm) - Porsche Panamera trắng: móp lõm sâu + rách sơn ở mép dưới cửa trước bên phụ và tai xe sau hốc bánh trước. Báo giá chính hãng Prestige Sports Cars (thay + sơn cửa trước phải, tai xe, sửa cột A dưới, phụ tùng kèm theo) 238.250.692đ gồm VAT; chủ xe đang làm hồ sơ bảo hiểm Liberty. LƯU Ý: đây là giá hãng xe sang — case này CHỈ dùng để chuẩn mức độ hư hại, KHÔNG dùng làm giá theo bộ phận (giá bồi thường vẫn theo bảng giá xe phổ thông).",
                        238_250_692, "storage/reference-damages/ref-21-porsche-panamera-cua.jpg"),
                new ReferenceDamage("REF_22", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Facebook - Audi A8 2023 (xanh rêu): va chạm với xe khách Vireak Buntham Express, hư góc trước trái (cản, đèn pha, tai xe). Ảnh hiện trường — vết hư bị che một phần bởi xe khách. Báo giá Audi HCM (CTy CP Liên Á Quốc Tế) ngày 23/06/2026: 428.068.800đ (riêng đèn pha 364.920.000đ). LƯU Ý: đây là giá hãng xe sang — case này CHỈ dùng để chuẩn mức độ hư hại, KHÔNG dùng làm giá theo bộ phận (giá bồi thường vẫn theo bảng giá xe phổ thông).",
                        428_068_800, "storage/reference-damages/ref-22-audi-a8-dau-xe.jpg"),
                new ReferenceDamage("REF_23", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Facebook nhóm Hội VinFast VF3 (chủ xe Lý Mai Linh, 05/02/2025) - VinFast VF3 vàng biển 30L-40728: vỡ đầu xe góc trước phải, nổ túi khí lái — ốp cua lốp xé mất, đèn pha vỡ, cản trước rách treo lệch, lót hốc bánh rách, khe cửa/tai xe hở. Báo giá sơ bộ chính hãng VinFast 04/02/2025: 34.094.405đ gồm VAT (phụ tùng 26.021.922đ + công 5.530.000đ + VAT 2.542.483đ; đèn pha phải 2.100.000đ, túi khí 1.380.556đ, hộp điều khiển túi khí 3.447.222đ...). LƯU Ý: báo giá sơ bộ, CHƯA gồm chi phí sửa pin dự kiến ~7.000.000đ (dòng để trống trong báo giá).",
                        34_094_405, "storage/reference-damages/ref-23-vf3-vang-dau-xe.jpg"),
                new ReferenceDamage("REF_23b", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Facebook nhóm Hội VinFast VF3 (chủ xe Lý Mai Linh, 05/02/2025) - VinFast VF3 vàng biển 30L-40728: vỡ đầu xe góc trước phải, nổ túi khí lái — ốp cua lốp xé mất, đèn pha vỡ, cản trước rách treo lệch, lót hốc bánh rách, khe cửa/tai xe hở. Báo giá sơ bộ chính hãng VinFast 04/02/2025: 34.094.405đ gồm VAT (phụ tùng 26.021.922đ + công 5.530.000đ + VAT 2.542.483đ; đèn pha phải 2.100.000đ, túi khí 1.380.556đ, hộp điều khiển túi khí 3.447.222đ...). LƯU Ý: báo giá sơ bộ, CHƯA gồm chi phí sửa pin dự kiến ~7.000.000đ (dòng để trống trong báo giá). (Ảnh 2/3 của case này - cùng mức giá báo giá.)",
                        34_094_405, "storage/reference-damages/ref-23b-vf3-vang-dau-xe.jpg"),
                new ReferenceDamage("REF_23c", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Facebook nhóm Hội VinFast VF3 (chủ xe Lý Mai Linh, 05/02/2025) - VinFast VF3 vàng biển 30L-40728: vỡ đầu xe góc trước phải, nổ túi khí lái — ốp cua lốp xé mất, đèn pha vỡ, cản trước rách treo lệch, lót hốc bánh rách, khe cửa/tai xe hở. Báo giá sơ bộ chính hãng VinFast 04/02/2025: 34.094.405đ gồm VAT (phụ tùng 26.021.922đ + công 5.530.000đ + VAT 2.542.483đ; đèn pha phải 2.100.000đ, túi khí 1.380.556đ, hộp điều khiển túi khí 3.447.222đ...). LƯU Ý: báo giá sơ bộ, CHƯA gồm chi phí sửa pin dự kiến ~7.000.000đ (dòng để trống trong báo giá). (Ảnh 3/3 của case này - cùng mức giá báo giá.)",
                        34_094_405, "storage/reference-damages/ref-23c-vf3-vang-dau-xe.jpg"),
                new ReferenceDamage("REF_24", "Trần xe / Nóc xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Thanh Niên (Hải Phòng, 29/03/2018) - Toyota RAV4 Limited: bị xe tải lật đè lên nóc — trần xe bẹp biến dạng, kính chắn gió vỡ nát, cột A cong, nắp capo móp, tai xe móp, mất gương, kính hông vỡ. Báo giá chính thức Toyota Hải Phòng 244.599.850đ gồm VAT (45 phụ tùng + 11 hạng mục sơn + 16 công việc thân xe), bên gây tai nạn đã nộp đủ tiền vào hãng ngày 23/04/2018. LƯU Ý: giá năm 2018 và là TỔNG cả vụ gồm kính/nội thất — case này dùng để chuẩn mức độ hư hại nặng (đặc biệt trần xe), KHÔNG chép nguyên tổng làm giá từng vết.",
                        244_599_850, "storage/reference-damages/ref-24-rav4-tran-xe.jpg"),
                new ReferenceDamage("REF_25", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế VBI + Thanh Niên (Đại lộ Thăng Long, 22/02/2022) - Kia Quoris đen va chạm xe container: đầu xe biến dạng hoàn toàn, nát đầu + cửa/hông trước phải (ảnh hiện trường ban đêm). Bảo hiểm VBI đã chi trả bồi thường tổn thất toàn bộ 1.479.500.000đ. LƯU Ý: đây là tiền bồi thường tổn thất TOÀN BỘ xe, không phải chi phí sửa từng bộ phận — case này CHỈ dùng để chuẩn mức độ hư hại nặng nhất (Mức 3).",
                        1_479_500_000, "storage/reference-damages/ref-25-quoris-dau-xe.jpg"),
                new ReferenceDamage("REF_26", "Toàn bộ xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế VietnamNet (Lào Cai, 29/09/2025) - VinFast VF5 Plus biển 21C-109.49 bị lũ cuốn, tìm thấy phủ kín bùn, biến dạng gần hoàn toàn (ảnh cẩu xe lên sàn). Bảo hiểm MIC đã chấp thuận bồi thường tổn thất toàn bộ 468.000.000đ (460.000.000đ giá trị xe sau khấu hao + 8.000.000đ cẩu kéo). LƯU Ý: đây là giá trị xe thỏa thuận khi tổn thất TOÀN BỘ, không phải chi phí sửa từng bộ phận — case này CHỈ dùng để chuẩn mức độ hư hại nặng nhất (Mức 3).",
                        468_000_000, "storage/reference-damages/ref-26-vf5-lu-cuon.jpg"),
                new ReferenceDamage("REF_27", "Hông xe (tai + cửa + gương)", 2, "Mức 2: Móp vừa",
                        "Case thực tế Gara Ô tô Mỹ Đình THC — Honda Brio: tai xe, 2 cánh cửa, hông xe và gương chiếu hậu bên lái bị dập/móp, khung xương vòng lốp bị chùn thủng. Báo giá chính thức của gara ngày 09/05/2020: 36.000.000đ trước thuế (tiền công 29.400.000đ + phụ tùng 6.600.000đ). Nguồn: otomydinhthc.com/phuc-hoi-xe-tai-nan-honda-brio",
                        36_000_000, "storage/reference-damages/ref-27-brio-hong-xe.jpg"),
                new ReferenceDamage("REF_27b", "Hông xe (tai + cửa + gương)", 2, "Mức 2: Móp vừa",
                        "Case thực tế Gara Ô tô Mỹ Đình THC — Honda Brio: tai xe, 2 cánh cửa, hông xe và gương chiếu hậu bên lái bị dập/móp, khung xương vòng lốp bị chùn thủng. Báo giá chính thức của gara ngày 09/05/2020: 36.000.000đ trước thuế (tiền công 29.400.000đ + phụ tùng 6.600.000đ). Nguồn: otomydinhthc.com/phuc-hoi-xe-tai-nan-honda-brio",
                        36_000_000, "storage/reference-damages/ref-27b-brio-hong-xe.jpg"),
                new ReferenceDamage("REF_27c", "Hông xe (tai + cửa + gương)", 2, "Mức 2: Móp vừa",
                        "Case thực tế Gara Ô tô Mỹ Đình THC — Honda Brio: tai xe, 2 cánh cửa, hông xe và gương chiếu hậu bên lái bị dập/móp, khung xương vòng lốp bị chùn thủng. Báo giá chính thức của gara ngày 09/05/2020: 36.000.000đ trước thuế (tiền công 29.400.000đ + phụ tùng 6.600.000đ). Nguồn: otomydinhthc.com/phuc-hoi-xe-tai-nan-honda-brio",
                        36_000_000, "storage/reference-damages/ref-27c-brio-hong-xe.jpg"),
                new ReferenceDamage("REF_28", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Gara Auto Hùng Tới (Nghệ An) — Toyota Fortuner trắng bị tai nạn nát toàn bộ phần đầu xe, kính chắn gió nứt vỡ, phải cẩu lên xe sàn. Báo giá in của CÔNG TY TNHH HÙNG TỜI tổng 322.340.000đ (gồm cả đại tu cơ khí/khung gầm, chưa xác minh đã thanh toán) — số tiền là tổng cả vụ đại tu, case này dùng chuẩn mức độ Mức 3. Nguồn: Facebook Gara Hùng Tời, bài 02/11/2026.",
                        322_340_000, "storage/reference-damages/ref-28-fortuner-nat-dau.jpg"),
                new ReferenceDamage("REF_28b", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Gara Auto Hùng Tới (Nghệ An) — Toyota Fortuner trắng bị tai nạn nát toàn bộ phần đầu xe, kính chắn gió nứt vỡ, phải cẩu lên xe sàn. Báo giá in của CÔNG TY TNHH HÙNG TỜI tổng 322.340.000đ (gồm cả đại tu cơ khí/khung gầm, chưa xác minh đã thanh toán) — số tiền là tổng cả vụ đại tu, case này dùng chuẩn mức độ Mức 3. Nguồn: Facebook Gara Hùng Tời, bài 02/11/2026.",
                        322_340_000, "storage/reference-damages/ref-28b-fortuner-nat-dau.jpg"),
                new ReferenceDamage("REF_29", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29b", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29b-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29c", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29c-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29d", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29d-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_29e", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mercedes-Benz GLC300 bị móp nắp cốp và vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1.500.000đ + sơn ~1.200.000đ + thay kính hậu ~8.000.000đ) — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-mercedes-glc300-mop-cop-vo-kinh-hau-gia-bao-nhieu",
                        10_700_000, "storage/reference-damages/ref-29e-glc300-mop-cop.jpg"),
                new ReferenceDamage("REF_30", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30b", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30b-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30c", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30c-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30d", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30d-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30e", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30e-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30f", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30f-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_30g", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Hyundai Tucson 2021 bị tai nạn nát hông bên lái, rách cửa sau, cản sau và đèn hậu hư nặng, gầm sau hư hỏng. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-sua-chua-hyundai-tucson-tai-nan-nat-hong-lai-rach-cua-sau",
                        80_000_000, "storage/reference-damages/ref-30g-tucson-nat-hong.jpg"),
                new ReferenceDamage("REF_31", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31b", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31b-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31c", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31c-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31d", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31d-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_31e", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Beijing X7 bị va chạm phần đầu: cản trước rách treo lủng lẳng, cụm đèn chiếu sáng vỡ, radar calang và lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-chua-xe-beijing-x7-bi-tai-nan-va-cham-phan-dau-vo-den-chieu-sang",
                        28_000_000, "storage/reference-damages/ref-31e-beijing-x7-dau-xe.jpg"),
                new ReferenceDamage("REF_32", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32b", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32b-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32c", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32c-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32d", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32d-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_32e", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Toyota Camry 2.4G đời 2012 bị dập nát phần đuôi: nắp cốp và khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau tháo rời móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cop-xe-toyota-camry-2-4g-vo-den-hau-hai-ben",
                        20_000_000, "storage/reference-damages/ref-32e-camry-dap-duoi.jpg"),
                new ReferenceDamage("REF_33", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33b", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33b-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33c", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33c-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33d", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33d-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_33e", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Mazda2 bị va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, cụm đèn lái nứt, góc cản trước rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-xe-mazda2-bi-tai-nan-va-cham-phan-bds-cua-sau",
                        8_000_000, "storage/reference-damages/ref-33e-mazda2-mop-hong.jpg"),
                new ReferenceDamage("REF_34", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34b", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34b-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34c", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34c-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34d", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34d-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_34e", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
                        "Case thực tế Garage Quang Đức — Mazda CX5 2018 màu trắng bị vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, nắp capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/phuc-hoi-xe-tai-nan-mazda-cx5-2018-mau-trang-vo-den-bien-dang-capo-tai-xe-son-chuan-phu-tung-chuan",
                        20_000_000, "storage/reference-damages/ref-34e-cx5-vo-dau.jpg"),
                new ReferenceDamage("REF_35", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35b", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35b-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35c", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35c-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35d", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35d-seltos-mop-cua.jpg"),
                new ReferenceDamage("REF_35e", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
                        "Case thực tế Garage Quang Đức — Kia Seltos 2021 bị móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh và lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — là ước tính của gara cho đúng chiếc xe này, chưa có hóa đơn thanh toán. Nguồn: quangducauto.com/sua-vet-mop-cua-xe-kia-seltos-2021-tai-nan",
                        10_000_000, "storage/reference-damages/ref-35e-seltos-mop-cua.jpg")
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
