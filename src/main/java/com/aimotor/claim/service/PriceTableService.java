package com.aimotor.claim.service;

import com.aimotor.claim.model.CustomerVehicle;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.text.Normalizer;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Bang gia tham chieu sua chua / thay the theo BO PHAN x MUC DO (xe pho thong,
 * KHONG phan biet hang/model xe), tong hop tu 12 nguon uy tin (MoMo, cac gara
 * lon, bao chi). File goc: src/main/resources/price-table.json - sua file do
 * roi khoi dong lai app la bang gia moi co hieu luc.
 *
 * Vai tro trong he thong: day la CAN CU DUY NHAT de AI dinh gia tung vet.
 * Ảnh mau REF_xx chi dung de nhan dien bo phan + muc do (so sanh hinh anh);
 * gia ghi tren anh mau la TONG TIEN CA VU cua case MoMo, KHONG phai gia cua
 * rieng bo phan. Neu doc file loi, dung ban rut gon de he thong van chay.
 *
 * Tu 08/12/2026: them bang gia that theo dung dong xe (model-price-table.json
 * v1.3, 49 dong xe, 132 gia) — gia phu tung lay theo dung dong xe truoc,
 * bang gia chung o tren chi la fallback cho xe ngoai 49 dong xe. O nao khong
 * co gia cong khai thi gia phu tung = 0 + co bao gia theo VIN, khong bi so.
 */
@Service
public class PriceTableService {

    private static final Logger log = LoggerFactory.getLogger(PriceTableService.class);
    private static final NumberFormat VND = NumberFormat.getInstance(new Locale("vi", "VN"));

    private final ObjectMapper objectMapper;
    private volatile String promptBlock;
    private volatile String promptBlockLuxury;
    private volatile List<PriceRow> priceRows;
    private volatile List<PriceRow> luxuryPriceRows;

    /** Bang gia that theo dung dong xe: modelKey -> (partKey -> {minVnd, maxVnd} gom cac bien the). */
    private volatile Map<String, Map<String, long[]>> modelPrices;
    /** Cac o "model:part" khong co gia cong khai trong bang gia theo dung dong xe. */
    private volatile Set<String> modelMissingPrices;
    private volatile List<ModelInfo> modelInfos;
    private volatile List<ModelPartInfo> modelPartInfos;
    /** Chi tiet tung dong gia theo dong xe (kem nguon/ghi chu) de hien bang bao gia khi chinh sua bao cao. */
    private volatile Map<String, List<ModelPriceDetail>> modelPriceDetails;
    private volatile String modelTableVersion = "";
    private volatile String modelTableUpdated = "";

    /** 1 dong trong bang bao gia phu tung theo dung dong xe. */
    public record ModelPriceDetail(String partKey, String partLabel, long minVnd, long maxVnd,
                                   String kind, String source, String note, boolean missing) {
    }

    /** Bang bao gia cua 1 dong xe: nhan dong xe + du 8 bo phan (o trong ghi missing). */
    public record ModelPriceSheet(boolean found, String modelKey, String modelLabel,
                                  String tableVersion, String tableUpdated,
                                  List<ModelPriceDetail> rows) {
    }

    /** 1 dong gia: bo phan x muc do x khoang gia (doc tu price-table.json). */
    public record PriceRow(String part, int severity, long minVnd, long maxVnd, String action) {
    }

    /** 1 dong xe trong bang gia theo dung dong xe (model-price-table.json). */
    public record ModelInfo(String key, String label) {
    }

    /** 1 bo phan trong bang gia theo dung dong xe. */
    public record ModelPartInfo(String key, String label) {
    }

    public PriceTableService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** Khoi van ban bang gia de chen vao System Prompt cho Gemini. */
    public String formatForPrompt() {
        return formatForPrompt(false);
    }

    public String formatForPrompt(boolean luxury) {
        if (!luxury) {
            String block = promptBlock;
            if (block == null) {
                synchronized (this) {
                    block = promptBlock;
                    if (block == null) {
                        block = load(false);
                        promptBlock = block;
                    }
                }
            }
            return block;
        }
        String block = promptBlockLuxury;
        if (block == null) {
            synchronized (this) {
                block = promptBlockLuxury;
                if (block == null) {
                    block = load(true);
                    promptBlockLuxury = block;
                }
            }
        }
        return block;
    }

    private String load(boolean luxury) {
        try (InputStream in = getClass().getResourceAsStream("/price-table.json")) {
            if (in == null) {
                log.warn("Khong tim thay price-table.json tren classpath, dung bang gia rut gon.");
                return fallbackBlock();
            }
            JsonNode root = objectMapper.readTree(in);
            String updated = root.path("updated").asText("");
            StringBuilder sb = new StringBuilder();
            sb.append(luxury
                    ? "BẢNG GIÁ THAM CHIẾU SỬA CHỮA / THAY THẾ (XE SANG, VND, chưa VAT, giá gara ngoài"
                    : "BẢNG GIÁ THAM CHIẾU SỬA CHỮA / THAY THẾ (xe phổ thông, VND, chưa VAT");
            if (!updated.isBlank()) sb.append(", cập nhật ").append(updated);
            sb.append(luxury
                    ? "): các ô có giá xe sang thật đã được thay bằng giá xe sang; ô còn lại vẫn là giá phổ thông (chưa có giá xe sang thật — cần báo giá hãng khi vượt khoảng). Giá tại đại lý chính hãng xe sang cao hơn nhiều lần.\n"
                    : ", tổng hợp từ 12 nguồn uy tín):\n");
            Map<String, PriceRow> luxOverride = new LinkedHashMap<>();
            if (luxury) {
                for (PriceRow lr : luxuryRows()) luxOverride.put(lr.part() + "|" + lr.severity(), lr);
            }
            Map<String, StringBuilder> byPart = new LinkedHashMap<>();
            for (JsonNode item : root.path("items")) {
                String part = item.path("part").asText();
                int sev = item.path("severity").asInt();
                PriceRow ov = luxOverride.get(part + "|" + sev);
                // Ghi ro % tac gia cua o (Muc 1 ~20%, Muc 2 ~50%, Muc 3 = 100%) de AI
                // khong nham voi thang 10 muc cua vet (Muc 2 = 11-20%).
                double ap = authoredPct(sev);
                String sevLabel = ap > 0 ? "Mức " + sev + " (~" + Math.round(ap * 100) + "%)" : "Mức " + sev;
                String line = String.format("%s (%s) %s-%s",
                        sevLabel,
                        ov != null && ov.action() != null && !ov.action().isBlank() ? ov.action() : item.path("action").asText(),
                        VND.format(ov != null ? ov.minVnd() : item.path("minVnd").asLong()),
                        VND.format(ov != null ? ov.maxVnd() : item.path("maxVnd").asLong()));
                byPart.computeIfAbsent(part, k -> new StringBuilder()).append(line).append("; ");
            }
            for (Map.Entry<String, StringBuilder> e : byPart.entrySet()) {
                String lines = e.getValue().toString().replaceAll("; $", "");
                sb.append("- ").append(e.getKey()).append(": ").append(lines).append("\n");
            }
            sb.append("MỐC KIỂM TRA TỔNG: ");
            boolean first = true;
            for (JsonNode a : root.path("caseLevelAnchors")) {
                if (!first) sb.append("; ");
                first = false;
                sb.append(a.path("label").asText()).append(" ")
                        .append(VND.format(a.path("minVnd").asLong())).append("-")
                        .append(VND.format(a.path("maxVnd").asLong()));
            }
            sb.append(".\n");
            for (JsonNode n : root.path("notes")) {
                sb.append("LƯU Ý: ").append(n.asText()).append("\n");
            }
            log.info("Da nap bang gia tham chieu: {} muc, cap nhat {}",
                    root.path("items").size(), updated);
            return sb.toString();
        } catch (Exception e) {
            log.warn("Khong doc duoc price-table.json, dung bang gia rut gon: {}", e.getMessage());
            return fallbackBlock();
        }
    }

    /** Doc cac dong gia (bo phan x muc do) de chot gia theo nac. Doc loi -> danh sach rong, giu nguyen gia AI. */
    private List<PriceRow> rows() {
        List<PriceRow> rows = priceRows;
        if (rows == null) {
            synchronized (this) {
                rows = priceRows;
                if (rows == null) {
                    rows = loadRows();
                    priceRows = rows;
                }
            }
        }
        return rows;
    }

    /** Cac dong gia theo phan khuc: xe sang = bang pho thong ghi de boi cac o co gia xe sang that. */
    private List<PriceRow> rows(boolean luxury) {
        if (!luxury) return rows();
        List<PriceRow> merged = new ArrayList<>(rows());
        for (PriceRow lr : luxuryRows()) {
            merged.removeIf(r -> r.part().equals(lr.part()) && r.severity() == lr.severity());
            merged.add(lr);
        }
        return merged;
    }

    private List<PriceRow> luxuryRows() {
        List<PriceRow> rows = luxuryPriceRows;
        if (rows == null) {
            synchronized (this) {
                rows = luxuryPriceRows;
                if (rows == null) {
                    rows = new ArrayList<>();
                    try (InputStream in = getClass().getResourceAsStream("/price-table-luxury.json")) {
                        if (in != null) {
                            JsonNode root = objectMapper.readTree(in);
                            for (JsonNode item : root.path("items")) {
                                rows.add(new PriceRow(item.path("part").asText(), item.path("severity").asInt(),
                                        item.path("minVnd").asLong(), item.path("maxVnd").asLong(),
                                        item.path("action").asText("")));
                            }
                        }
                    } catch (Exception e) {
                        log.warn("Khong doc duoc price-table-luxury.json: {}", e.getMessage());
                    }
                    luxuryPriceRows = rows;
                }
            }
        }
        return rows;
    }

    private List<PriceRow> loadRows() {
        List<PriceRow> rows = new ArrayList<>();
        try (InputStream in = getClass().getResourceAsStream("/price-table.json")) {
            if (in == null) return rows;
            JsonNode root = objectMapper.readTree(in);
            for (JsonNode item : root.path("items")) {
                rows.add(new PriceRow(item.path("part").asText(), item.path("severity").asInt(),
                        item.path("minVnd").asLong(), item.path("maxVnd").asLong(),
                        item.path("action").asText("")));
            }
        } catch (Exception e) {
            log.warn("Khong doc duoc bang gia de chot nac: {}", e.getMessage());
        }
        return rows;
    }

    // ------------------------------------------------------------ Bang gia theo dung dong xe
    // (model-price-table.json v1.7, 53 dong xe, 165 gia that). Gia phu tung lay
    // theo dung dong xe truoc; bang gia chung o tren chi la fallback.

    /** Ma dong xe viet tat khong co trong nhan bang gia (VD E200/E300 chi co trong ngoac cua E-Class). */
    private static final Map<String, String> MODEL_CODE_SYNONYMS = Map.ofEntries(
            Map.entry("e200", "eClass"), Map.entry("e300", "eClass"),
            Map.entry("520i", "bmw5"), Map.entry("530i", "bmw5"),
            Map.entry("hrv", "hrv"), Map.entry("crv", "crv"), Map.entry("cx5", "cx5"),
            Map.entry("cx3", "cx3"),
            Map.entry("vf3", "vf3"), Map.entry("vf5", "vf5"),
            Map.entry("vf6", "vf6"), Map.entry("vf7", "vf7"), Map.entry("vf8", "vf8"));

    /**
     * Chi tiet trong bang gia chi tiet dai dien cho CA BO PHAN (vo/cum thay moi):
     * gia that theo dung dong xe cua bo phan do chi ap cho chi tiet nay; cac
     * chi tiet con (bong den, ban le...) van lay gia rieng trong bang chi tiet.
     * Neu ap gia nguyen cum cho moi chi tiet thi 1 vet se bi tinh trung gia
     * nhieu lan (VD den pha C-Class 47tr x 2 chi tiet = 94tr cho 1 den).
     */
    private static final Map<String, String> ASSEMBLY_COMPONENTS = Map.of(
            "Cản trước / Cản sau", "vo can nhua",
            "Đèn pha", "nguyen cum den pha",
            "Đèn hậu", "nguyen cum den hau",
            "Kính chắn gió", "kinh chan gio thay moi",
            "Cánh cửa", "ton vo ngoai",
            "Tai xe / Vè (dè)", "tai sau han lien than");

    private Map<String, Map<String, long[]>> modelPrices() {
        Map<String, Map<String, long[]>> m = modelPrices;
        if (m == null) {
            synchronized (this) {
                m = modelPrices;
                if (m == null) {
                    loadModelPrices();
                    m = modelPrices;
                }
            }
        }
        return m;
    }

    private Set<String> modelMissingPrices() {
        Set<String> s = modelMissingPrices;
        if (s == null) {
            modelPrices();
            s = modelMissingPrices;
        }
        return s;
    }

    private List<ModelInfo> modelInfos() {
        List<ModelInfo> l = modelInfos;
        if (l == null) {
            modelPrices();
            l = modelInfos;
        }
        return l;
    }

    private List<ModelPartInfo> modelPartInfos() {
        List<ModelPartInfo> l = modelPartInfos;
        if (l == null) {
            modelPrices();
            l = modelPartInfos;
        }
        return l;
    }

    /**
     * Nap bang gia that theo dung dong xe (model-price-table.json v1.3):
     * 49 dong xe, 132 gia, 285 o chua co gia cong khai. Nhieu bien the cua
     * cung 1 o (VD den pha Vios halogen + LED) thi gom thanh 1 khoang:
     * min nho nhat, max lon nhat. Doc loi -> bang rong, he thong tu fallback
     * sang bang gia chung (khong crash).
     */
    private void loadModelPrices() {
        Map<String, Map<String, long[]>> prices = new LinkedHashMap<>();
        Map<String, List<ModelPriceDetail>> details = new LinkedHashMap<>();
        Set<String> missing = new HashSet<>();
        List<ModelInfo> models = new ArrayList<>();
        List<ModelPartInfo> parts = new ArrayList<>();
        try (InputStream in = getClass().getResourceAsStream("/model-price-table.json")) {
            if (in == null) {
                log.warn("Khong tim thay model-price-table.json tren classpath, bang gia theo dong xe rong.");
            } else {
                JsonNode root = objectMapper.readTree(in);
                modelTableVersion = root.path("version").asText("");
                modelTableUpdated = root.path("updated").asText("");
                Map<String, String> partLabels = new LinkedHashMap<>();
                for (JsonNode p : root.path("parts")) {
                    partLabels.put(p.path("key").asText(), p.path("label").asText(""));
                }
                for (JsonNode m : root.path("models")) {
                    models.add(new ModelInfo(m.path("key").asText(), m.path("label").asText("")));
                }
                for (JsonNode p : root.path("parts")) {
                    parts.add(new ModelPartInfo(p.path("key").asText(), p.path("label").asText("")));
                }
                for (JsonNode p : root.path("prices")) {
                    String model = p.path("model").asText();
                    String part = p.path("part").asText();
                    if (model.isBlank() || part.isBlank()) continue;
                    long min = p.path("minVnd").asLong();
                    long max = p.path("maxVnd").asLong();
                    if (min <= 0 || max <= 0) continue;
                    long[] cur = prices.computeIfAbsent(model, k -> new LinkedHashMap<>())
                            .computeIfAbsent(part, k -> new long[]{Long.MAX_VALUE, 0});
                    cur[0] = Math.min(cur[0], min);
                    cur[1] = Math.max(cur[1], max);
                    details.computeIfAbsent(model, k -> new ArrayList<>()).add(new ModelPriceDetail(
                            part, partLabels.getOrDefault(part, part), min, max,
                            p.path("kind").asText(""), p.path("source").asText(""),
                            p.path("note").asText(""), false));
                }
                for (JsonNode cell : root.path("missingPrices")) {
                    String s = cell.asText("");
                    if (!s.isBlank()) missing.add(s);
                }
                log.info("Da nap bang gia theo dung dong xe: {} dong xe, {} o co gia, {} o chua co gia cong khai",
                        models.size(),
                        prices.values().stream().mapToInt(Map::size).sum(), missing.size());
            }
        } catch (Exception e) {
            log.warn("Khong doc duoc model-price-table.json: {}", e.getMessage());
        }
        modelPrices = prices;
        modelMissingPrices = missing;
        modelInfos = models;
        modelPartInfos = parts;
        modelPriceDetails = details;
    }

    /**
     * Bang bao gia phu tung cua dung dong xe (hang + model da xac nhan tren ho
     * so) de giam dinh vien xem khi chinh sua gia bao cao: du 8 bo phan, o nao
     * co gia that thi ghi gia + loai hang + nguon + ghi chu, o trong ghi
     * missing (khong co gia cong khai — bao gia theo VIN). Xe khong map duoc
     * vao bang thi found = false.
     */
    public ModelPriceSheet modelPriceSheet(String brand, String model) {
        modelPrices(); // dam bao da nap bang
        // Hop dong xe nao thi chi hien bang bao gia cua dung dong xe do:
        // bat buoc co ca hang + model da xac nhan, khong doan theo model
        // khong (tranh nham dong xe trung ten khac hang), khong fallback
        // sang bang gia chung hay dong xe khac.
        if (brand == null || brand.isBlank() || model == null || model.isBlank()) {
            return new ModelPriceSheet(false, null, null, modelTableVersion, modelTableUpdated, List.of());
        }
        CustomerVehicle probe = new CustomerVehicle();
        probe.setBrand(brand);
        probe.setModel(model);
        String key = modelKeyFor(probe);
        if (key == null) {
            return new ModelPriceSheet(false, null, null, modelTableVersion, modelTableUpdated, List.of());
        }
        String label = key;
        for (ModelInfo m : modelInfos()) {
            if (m.key().equals(key)) { label = m.label(); break; }
        }
        Map<String, List<ModelPriceDetail>> byPart = new LinkedHashMap<>();
        List<ModelPriceDetail> all = modelPriceDetails == null ? List.of()
                : modelPriceDetails.getOrDefault(key, List.of());
        for (ModelPriceDetail d : all) {
            byPart.computeIfAbsent(d.partKey(), k -> new ArrayList<>()).add(d);
        }
        List<ModelPriceDetail> rows = new ArrayList<>();
        for (ModelPartInfo part : modelPartInfos()) {
            List<ModelPriceDetail> ds = byPart.get(part.key());
            if (ds == null || ds.isEmpty()) {
                rows.add(new ModelPriceDetail(part.key(), part.label(), 0, 0, "", "",
                        "Không có giá công khai — báo giá theo VIN", true));
            } else {
                rows.addAll(ds);
            }
        }
        return new ModelPriceSheet(true, key, label, modelTableVersion, modelTableUpdated, rows);
    }

    /**
     * 3 nac gia {min, giua, max} cua o (dong xe x bo phan x muc do) trong bang
     * gia that theo dung dong xe: min/max lay tu prices[] cua dung model +
     * part, nhan voi % muc do (Muc n = n x 10%, VD Muc 1 x0,1; Muc 5 x0,5;
     * Muc 10 x1,0); nac giua = (min + max) / 2. O khong co trong prices[]
     * (nam trong missingPrices[]) -> null.
     */
    public long[] anchorsForModel(String modelKey, String partKey, int severityLevel) {
        if (modelKey == null || modelKey.isBlank() || partKey == null || partKey.isBlank()) return null;
        Map<String, long[]> byPart = modelPrices().get(modelKey);
        if (byPart == null) return null;
        long[] range = byPart.get(partKey);
        if (range == null) return null;
        double pct = modelSeverityPercent(severityLevel);
        long min = Math.round(range[0] * pct);
        long max = Math.round(range[1] * pct);
        return new long[]{min, (min + max) / 2, max};
    }

    /** % muc do cua bang gia theo dong xe: Muc n = n x 10% (Muc 1 = 10%, Muc 10 = 100%). */
    private static double modelSeverityPercent(int severityLevel) {
        return Math.min(10, Math.max(1, severityLevel)) / 10.0;
    }

    /**
     * Map ho so xe (hang + model) sang key trong bang gia theo dung dong xe:
     * Vios -> vios, Corolla Cross -> corollaCross, C200/C300 -> mercedesC,
     * 320i/330i -> bmw3, E200/E300 -> eClass, 520i/530i -> bmw5, K3/Cerato -> k3...
     * So khop khong phan biet hoa/thuong, bo dau. Xe nao khong map duoc thi
     * tra ve null (ben goi fallback sang bang gia chung + gan co).
     * Luu y: bang gia khong co chieu nam san xuat — gia chi theo dong xe.
     */
    public String modelKeyFor(CustomerVehicle vehicle) {
        if (vehicle == null) return null;
        String model = vehicle.getModel();
        if (model == null || model.isBlank()) return null;
        String normModel = normalize(model);
        if (normModel.isBlank()) return null;
        // Ho so co the da luu san key (VD "vios").
        for (ModelInfo m : modelInfos()) {
            if (m.key().equals(normModel)) return m.key();
        }
        String[] modelTokens = normModel.split(" ");
        if (modelTokens.length == 1) {
            String syn = MODEL_CODE_SYNONYMS.get(modelTokens[0]);
            if (syn != null) return syn;
        }
        List<String> brandTokens = new ArrayList<>();
        if (vehicle.getBrand() != null && !vehicle.getBrand().isBlank()) {
            for (String b : normalize(vehicle.getBrand()).split(" ")) {
                if (!b.isBlank()) brandTokens.add(b);
            }
        }
        String found = null;
        int foundLabelTokens = Integer.MAX_VALUE;
        for (ModelInfo m : modelInfos()) {
            List<String> labelTokens = List.of(normalize(m.label()).split(" "));
            boolean allModel = true;
            for (String t : modelTokens) {
                if (!labelTokens.contains(t)) { allModel = false; break; }
            }
            if (!allModel) continue;
            boolean brandOk = brandTokens.isEmpty();
            for (String b : brandTokens) {
                if (labelTokens.contains(b)) { brandOk = true; break; }
            }
            if (!brandOk) continue;
            // Nhieu dong cung khop (VD "Innova" khop ca Innova va Innova Cross):
            // uu tien nhan ngan nhat = khop sat nhat; hoa nhau thi mo ho, tra null.
            if (labelTokens.size() < foundLabelTokens) {
                found = m.key();
                foundLabelTokens = labelTokens.size();
            } else if (labelTokens.size() == foundLabelTokens) {
                return null;
            }
        }
        return found;
    }

    /**
     * Khoi van ban bang gia cua dung 1 dong xe de chen vao System Prompt — U5
     * (10/12/2026): moi bo phan CHI 1 DONG (min-max o Muc 10 = 100%) + quy tac
     * Muc n = n×10%. Truoc day liet ke ca 10 muc / bo phan (80 con so) lam
     * prompt dai va AI nhieu.
     */
    public String formatModelPricesForPrompt(String modelKey) {
        if (modelKey == null || modelKey.isBlank()) return "";
        Map<String, long[]> byPart = modelPrices().get(modelKey);
        if (byPart == null || byPart.isEmpty()) return "";
        String label = "";
        for (ModelInfo m : modelInfos()) {
            if (m.key().equals(modelKey)) { label = m.label(); break; }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("BẢNG GIÁ THEO ĐÚNG DÒNG XE (").append(label.isBlank() ? modelKey : label)
                .append(", VND, chưa VAT, giá thay mới hoàn toàn 1 cái / 1 bên / 1 cụm, ở Mức 10 = 100%):\n");
        for (ModelPartInfo part : modelPartInfos()) {
            long[] r = byPart.get(part.key());
            if (r == null) {
                sb.append("- ").append(part.label()).append(": chưa có giá công khai — báo giá theo VIN.\n");
                continue;
            }
            sb.append("- ").append(part.label()).append(": ")
                    .append(VND.format(r[0])).append("-").append(VND.format(r[1])).append("\n");
        }
        sb.append("Mức độ n = n×10% giá trên (Mức 1 = 10%, Mức 5 = 50%, Mức 10 = 100%).\n");
        return sb.toString();
    }

    /**
     * Key bo phan trong bang gia theo dung dong xe cho 1 vet (ten AI goi):
     * Den pha -> headlight, Den hau -> taillight, Kinh chan gio -> windshield,
     * Cua sau -> rearDoor, Tai xe sau -> rearFender, Can truoc/sau -> frontBumper/rearBumper.
     * Bo phan khong co trong bang 8 bo phan, hoac cua/tai/can khong ro truoc/sau -> null.
     */
    public String modelPartKey(String aiPartName) {
        String canon = canonicalPart(aiPartName);
        if (canon == null) return null;
        List<String> tokens = aiPartName == null ? List.of()
                : List.of(normalize(aiPartName).split(" "));
        boolean hasSau = tokens.contains("sau");
        boolean hasTruoc = tokens.contains("truoc");
        return switch (canon) {
            case "Đèn pha" -> "headlight";
            case "Đèn hậu" -> "taillight";
            case "Kính chắn gió" -> "windshield";
            case "Cánh cửa" -> (hasSau && !hasTruoc) ? "rearDoor" : null;
            case "Tai xe / Vè (dè)" -> (hasSau && !hasTruoc) ? "rearFender" : null;
            case "Cản trước / Cản sau" -> {
                if (hasTruoc && !hasSau) yield "frontBumper";
                if (hasSau && !hasTruoc) yield "rearBumper";
                yield null;
            }
            default -> null;
        };
    }

    /**
     * Key bo phan trong bang gia theo dung dong xe cho 1 CHI TIET cau thanh:
     * chi tiet dai dien cho ca bo phan (VD "Nguyen cum den pha") thi lay gia
     * cua bo phan do; chi tiet "Loa cua" thi lay gia loa cua; cac chi tiet
     * con khac thi null (lay gia rieng trong bang chi tiet).
     */
    public String modelPartKeyForComponent(String canonicalPart, String aiPartName, String componentName) {
        if (componentName != null && normalize(componentName).equals("loa cua")) return "doorSpeaker";
        if (canonicalPart == null || componentName == null) return null;
        String assembly = ASSEMBLY_COMPONENTS.get(canonicalPart);
        if (assembly != null && normalize(componentName).equals(assembly)) {
            return modelPartKey(aiPartName);
        }
        return null;
    }

    /** O (dong xe x bo phan) co nam trong danh sach chua co gia cong khai khong. */
    public boolean isModelPriceMissing(String modelKey, String partKey) {
        if (modelKey == null || partKey == null) return false;
        return modelMissingPrices().contains(modelKey + ":" + partKey);
    }

    /**
     * Tu khoa nhan dien tung bo phan trong bang gia (da bo dau, tach theo tu).
     * AI goi ten bo phan kieu gi cung duoc ("Cua sau trai", "Canh cua ben phai"...)
     * mien la chua dung tu khoa — de gop dung vet cua cung 1 bo phan qua cac lan chay.
     * So theo TU (khong so chuoi con): "canh" khong chua "can", tranh nhan nham.
     */
    private static final Map<String, List<String>> PART_KEYWORDS = Map.ofEntries(
            Map.entry("Cản trước / Cản sau", List.of("can truoc", "can sau", "can")),
            Map.entry("Cánh cửa", List.of("canh cua", "cua")),
            Map.entry("Nắp capo", List.of("nap capo", "capo")),
            Map.entry("Trần xe / Nóc xe", List.of("tran xe", "noc xe", "mui xe")),
            Map.entry("Nắp cốp / Đuôi xe", List.of("nap cop", "cop", "duoi xe")),
            Map.entry("Tai xe / Vè (dè)", List.of("tai xe", "ve", "de")),
            Map.entry("Đèn pha", List.of("den pha")),
            Map.entry("Đèn hậu", List.of("den hau")),
            Map.entry("Kính chắn gió", List.of("kinh chan gio", "kinh")),
            Map.entry("Gương chiếu hậu", List.of("guong")),
            Map.entry("Khung sườn / Kết cấu", List.of("khung suon", "khung", "ket cau")),
            Map.entry("Động cơ (thủy kích)", List.of("dong co", "thuy kich")));

    /** Ten bo phan trong bang gia gan nhat voi ten AI goi (VD "Cua sau trai" -> "Cánh cửa"); khong khop -> null. */
    public String canonicalPart(String aiPartName) {
        if (aiPartName == null || aiPartName.isBlank()) return null;
        List<String> tokens = List.of(normalize(aiPartName).split(" "));
        for (Map.Entry<String, List<String>> e : PART_KEYWORDS.entrySet()) {
            for (String kw : e.getValue()) {
                if (containsTokens(tokens, List.of(kw.split(" ")))) return e.getKey();
            }
        }
        return null;
    }

    /**
     * Khoa gop vet qua cac lan chay: bo phan chuan + ben (trai/phai/truoc/sau).
     * "Canh cua ben phai (truoc va sau)" va "Cua phai (truoc va sau)" ve chung 1 khoa;
     * "Cua truoc phai" va "Cua sau phai" khac nhau nho ben.
     */
    public String groupKey(String aiPartName) {
        String canon = canonicalPart(aiPartName);
        String base = canon != null ? normalize(canon)
                : normalize(aiPartName == null ? "" : aiPartName);
        List<String> tokens = aiPartName == null ? List.of()
                : List.of(normalize(aiPartName).split(" "));
        // U1 (10/12/2026): chi giu ben CO NGHIA voi bo phan do. Can truoc/sau,
        // nap cop/capo, kinh, tran la 1 khoi duy nhat — trai/phai trong ten AI
        // ("Can truoc (phai)" vs "Can truoc ben trai") la cung 1 vet, khong
        // duoc tach nhom. Chi cua / den pha / den hau / tai xe / guong moi
        // phan trai/phai (cua them truoc/sau).
        List<String> meaningful;
        if (canon == null) {
            meaningful = List.of("trai", "phai", "truoc", "sau");
        } else {
            meaningful = switch (canon) {
                case "Cánh cửa" -> List.of("trai", "phai", "truoc", "sau");
                case "Tai xe / Vè (dè)", "Đèn pha", "Đèn hậu", "Gương chiếu hậu" -> List.of("trai", "phai");
                case "Cản trước / Cản sau" -> List.of("truoc", "sau");
                default -> List.of();
            };
        }
        StringBuilder sides = new StringBuilder();
        for (String s : meaningful) {
            if (tokens.contains(s)) {
                if (sides.length() > 0) sides.append(',');
                sides.append(s);
            }
        }
        return base + "|" + sides;
    }

    /**
     * 3 nac gia {min, giua, max} cua o (bo phan x muc do) tren thang 10 muc
     * (muc n = n x 10%): bang gia chung chi viet 3 muc tac gia o 20/50/100%
     * nen noi suy tuyen tinh giua 2 o ke tren truc %; duoi muc thap nhat da
     * viet (Muc 1 = 10%) thi co gia cua o thap nhat theo ti le %; tren muc
     * cao nhat da viet thi lay nguyen o cao nhat (khong ngoai suy). Khong co
     * o nao cua bo phan -> null (ben goi de 0 + co bao gia theo VIN).
     */
    public long[] anchorsFor(String partName, int severityLevel) {
        return anchorsFor(partName, severityLevel, false);
    }

    public long[] anchorsFor(String partName, int severityLevel, boolean luxury) {
        if (partName == null || partName.isBlank()) return null;
        TreeMap<Double, PriceRow> byPct = authoredRowsByPct(partName, luxury);
        if (byPct.isEmpty()) return null;
        double pct = Math.min(10, Math.max(1, severityLevel)) / 10.0;
        Map.Entry<Double, PriceRow> floor = byPct.floorEntry(pct);
        Map.Entry<Double, PriceRow> ceil = byPct.ceilingEntry(pct);
        long min;
        long max;
        if (floor != null && ceil != null && floor.getKey().equals(ceil.getKey())) {
            min = floor.getValue().minVnd();
            max = floor.getValue().maxVnd();
        } else if (floor == null) {
            // Duoi muc thap nhat da viet: co gia cua o do theo ti le % (VD Muc 1
            // = 10% thi lay 1/2 o tac gia o 20%).
            PriceRow r = ceil.getValue();
            double f = pct / ceil.getKey();
            min = Math.round(r.minVnd() * f);
            max = Math.round(r.maxVnd() * f);
        } else if (ceil == null) {
            // Tren muc cao nhat da viet: lay nguyen o cao nhat, khong ngoai suy.
            min = floor.getValue().minVnd();
            max = floor.getValue().maxVnd();
        } else {
            // Noi suy tuyen tinh giua 2 o ke tren truc % (VD Muc 7 = 70% nam
            // giua o 50% va o 100%).
            double t = (pct - floor.getKey()) / (ceil.getKey() - floor.getKey());
            min = Math.round(floor.getValue().minVnd()
                    + t * (ceil.getValue().minVnd() - floor.getValue().minVnd()));
            max = Math.round(floor.getValue().maxVnd()
                    + t * (ceil.getValue().maxVnd() - floor.getValue().maxVnd()));
        }
        long mid = (min + max) / 2;
        return new long[]{min, mid, max};
    }

    /** % tac gia cua 1 muc trong bang gia chung: severity 1 -> 20%, 2 -> 50%, 3 -> 100%. */
    private static double authoredPct(int severity) {
        return switch (severity) {
            case 1 -> 0.2;
            case 2 -> 0.5;
            case 3 -> 1.0;
            default -> -1;
        };
    }

    /** Cac o da viet cua 1 bo phan trong bang gia chung, khoa theo % tac gia (0.2/0.5/1.0). */
    private TreeMap<Double, PriceRow> authoredRowsByPct(String partName, boolean luxury) {
        TreeMap<Double, PriceRow> byPct = new TreeMap<>();
        String canon = canonicalPart(partName);
        for (PriceRow row : rows(luxury)) {
            if (canon != null ? !row.part().equals(canon) : !matchesPart(normalize(partName), row.part())) continue;
            double pct = authoredPct(row.severity());
            if (pct > 0) byPct.putIfAbsent(pct, row);
        }
        return byPct;
    }

    /** Cach sua de xuat cua o (bo phan x muc do): VD "Son dam", "Go + son", "Thay moi + son"; khong co o -> null.
     *  Thang 10 muc: lay cach sua cua o tac gia gan % cua muc nhat. */
    public String actionFor(String partName, int severityLevel) {
        return actionFor(partName, severityLevel, false);
    }

    public String actionFor(String partName, int severityLevel, boolean luxury) {
        if (partName == null || partName.isBlank()) return null;
        TreeMap<Double, PriceRow> byPct = authoredRowsByPct(partName, luxury);
        if (byPct.isEmpty()) return null;
        double pct = Math.min(10, Math.max(1, severityLevel)) / 10.0;
        Map.Entry<Double, PriceRow> best = null;
        double bestDist = Double.MAX_VALUE;
        for (Map.Entry<Double, PriceRow> e : byPct.entrySet()) {
            double d = Math.abs(e.getKey() - pct);
            if (d < bestDist) { bestDist = d; best = e; }
        }
        String action = best == null ? null : best.getValue().action();
        return action == null || action.isBlank() ? null : action;
    }

    private static boolean containsTokens(List<String> tokens, List<String> keyword) {
        if (keyword.isEmpty() || keyword.size() > tokens.size()) return false;
        for (int i = 0; i + keyword.size() <= tokens.size(); i++) {
            if (tokens.subList(i, i + keyword.size()).equals(keyword)) return true;
        }
        return false;
    }

    /**
     * Chot gia AI dua ve nac gan nhat cua o (bo phan x muc do): min / giua / max.
     * Gia van len xuong theo muc do hu hai that (nhe -> min, nang -> max), chi
     * khong cho chon so le giua cac nac nua. Khong khop o nao (bo phan la, muc
     * do khong co trong bang) -> tra nguyen gia AI.
     */
    public long snapToAnchor(String partName, int severityLevel, long price) {
        return snapToAnchor(partName, severityLevel, price, false);
    }

    public long snapToAnchor(String partName, int severityLevel, long price, boolean luxury) {
        if (partName == null || partName.isBlank() || price <= 0) return price;
        long[] anchors = anchorsFor(partName, severityLevel, luxury);
        if (anchors == null) return price;
        long best = anchors[0];
        long bestDist = Math.abs(price - best);
        for (int i = 1; i < anchors.length; i++) {
            long d = Math.abs(price - anchors[i]);
            if (d < bestDist) { bestDist = d; best = anchors[i]; }
        }
        return best;
    }

    /** Ten bo phan trong bang co the gom nhieu phuong an cach nhau bang '/' (VD 'Can truoc / Can sau'). */
    private boolean matchesPart(String normalizedAiPart, String tablePart) {
        for (String alt : tablePart.split("/")) {
            String a = normalize(alt.replaceAll("\\(.*?\\)", ""));
            if (a.isBlank()) continue;
            if (normalizedAiPart.contains(a) || a.contains(normalizedAiPart)) return true;
        }
        return false;
    }

    /** Bo dau tieng Viet + chu thuong + chi giu chu cai/so/khoang trang (de so ten bo phan). Chu y: 'đ' khong tach duoc bang NFD nen phai doi thanh 'd' truoc (neu khong "Đèn pha" thanh "en pha" va khong khop tu khoa nao). */
    private static String normalize(String s) {
        String n = s.replace('đ', 'd').replace('Đ', 'd');
        n = Normalizer.normalize(n, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll(" +", " ").trim();
    }

    /** Ban rut gon dung khi khong doc duoc file JSON - he thong van dinh gia duoc. */
    private String fallbackBlock() {
        return "BẢNG GIÁ THAM CHIẾU RÚT GỌN (MoMo, bảo hiểm thân vỏ): "
                + "va quẹt nhỏ 2.000.000-3.000.000; va chạm nặng 30.000.000-80.000.000; "
                + "thủy kích 20.000.000-60.000.000. "
                + "Sơn dặm 1 chi tiết 500.000-1.500.000; gò + sơn 1 vùng móp 800.000-3.000.000; "
                + "thay cản + sơn 2.000.000-5.000.000; thay capo + sơn 3.700.000-8.000.000; "
                + "thay vỏ cửa + sơn 4.000.000-10.000.000; thay kính chắn gió 5.000.000-10.000.000.\n"
                + "LƯU Ý: giá KHÔNG phụ thuộc hãng/model xe. Vượt bảng thì chuyển thẩm định viên, KHÔNG tự nhân hệ số.\n";
    }
}
