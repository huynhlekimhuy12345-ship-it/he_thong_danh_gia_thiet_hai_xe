package com.aimotor.claim.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.text.Normalizer;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Bang gia theo CHI TIET CAU THANH (component-table.json): moi bo phan chia
 * thanh cac chi tiet (khung vo / kinh-gioang / co khi-dien tu / noi that),
 * moi chi tiet co gia phu tung thay moi + cong thao lap/go + son.
 * AI liet ke chi tiet bi hu + quyet SUA/THAY tung chi tiet; backend chot tung
 * khoan ve nac min/giua/max cua bang nay (giong co che chong chenh gia cu).
 * Chi tiet co gia 0 = khong co gia cong khai, can bao gia hang/kiem tra truc tiep.
 */
@Service
public class ComponentTableService {

    private static final Logger log = LoggerFactory.getLogger(ComponentTableService.class);
    private static final NumberFormat VND = NumberFormat.getInstance(new Locale("vi", "VN"));

    /** Chi tiet panel kim loai: thay moi phai son ca mat trong + mat ngoai (he so x2). */
    private static final Set<String> PANEL_COMPONENTS = Set.of(
            "Tôn vỏ ngoài", "Tôn capo", "Vỏ cốp", "Tai trước (bắt vít)", "Tai sau (hàn liền thân)", "Tôn nóc");

    public record ComponentRow(String part, String name, String group, boolean repairable,
                               long partMin, long partMax, long laborMin, long laborMax,
                               long paintMin, long paintMax) {
        public long totalMin() { return partMin + laborMin + paintMin; }
        public long totalMax() { return partMax + laborMax + paintMax; }
    }

    private final ObjectMapper objectMapper;
    private volatile List<ComponentRow> rows;
    private volatile List<ComponentRow> luxuryOverrides;
    private volatile List<ComponentRow> luxuryMergedRows;
    private volatile String promptBlock;
    private volatile String promptBlockLuxury;
    private volatile double replacePanelFactor = 2.5;
    private volatile double blendFactor = 0.5;
    private volatile double triCoatBlendFactor = 0.7;

    public ComponentTableService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    private List<ComponentRow> rows() {
        List<ComponentRow> r = rows;
        if (r == null) {
            synchronized (this) {
                r = rows;
                if (r == null) {
                    r = loadRows();
                    rows = r;
                }
            }
        }
        return r;
    }

    /** Bang chi tiet theo phan khuc: xe sang dung ban gop (chi tiet co gia xe sang that ghi de, con lai giu gia pho thong). */
    private List<ComponentRow> rows(boolean luxury) {
        if (!luxury) return rows();
        List<ComponentRow> merged = luxuryMergedRows;
        if (merged == null) {
            synchronized (this) {
                merged = luxuryMergedRows;
                if (merged == null) {
                    merged = new ArrayList<>(rows());
                    for (ComponentRow lr : luxuryOverrides()) {
                        int idx = -1;
                        for (int i = 0; i < merged.size(); i++) {
                            ComponentRow r = merged.get(i);
                            if (r.part().equals(lr.part()) && r.name().equals(lr.name())) { idx = i; break; }
                        }
                        if (idx >= 0) merged.set(idx, lr); else merged.add(lr);
                    }
                    luxuryMergedRows = merged;
                }
            }
        }
        return merged;
    }

    private List<ComponentRow> luxuryOverrides() {
        List<ComponentRow> r = luxuryOverrides;
        if (r == null) {
            synchronized (this) {
                r = luxuryOverrides;
                if (r == null) {
                    r = loadRowsFrom("/component-table-luxury.json", false);
                    luxuryOverrides = r;
                }
            }
        }
        return r;
    }

    /** Chi tiet co gia xe sang THAT trong bang xe sang khong (de gan co khi phai dung tam gia pho thong). */
    public boolean hasLuxuryPrice(String canonicalPart, String aiComponentName) {
        if (aiComponentName == null || aiComponentName.isBlank()) return false;
        String norm = normalize(aiComponentName);
        for (ComponentRow r : luxuryOverrides()) {
            if (canonicalPart != null && !r.part().equals(canonicalPart)) continue;
            String rn = normalize(r.name());
            if (norm.contains(rn) || rn.contains(norm)) return true;
            int score = 0;
            for (String tok : rn.split(" ")) {
                if (tok.length() >= 3 && norm.contains(tok)) score++;
            }
            if (score >= 2) return true;
        }
        return false;
    }

    private List<ComponentRow> loadRows() {
        return loadRowsFrom("/component-table.json", true);
    }

    private List<ComponentRow> loadRowsFrom(String resource, boolean applyPaintRules) {
        List<ComponentRow> out = new ArrayList<>();
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            if (in == null) return out;
            JsonNode root = objectMapper.readTree(in);
            if (applyPaintRules) {
                JsonNode pr = root.path("paintRules");
                if (pr.has("replacePanelFactor")) replacePanelFactor = pr.path("replacePanelFactor").asDouble(2.5);
                if (pr.has("blendFactor")) blendFactor = pr.path("blendFactor").asDouble(0.5);
                if (pr.has("triCoatBlendFactor")) triCoatBlendFactor = pr.path("triCoatBlendFactor").asDouble(0.7);
            }
            for (JsonNode p : root.path("parts")) {
                String part = p.path("part").asText();
                for (JsonNode c : p.path("components")) {
                    out.add(new ComponentRow(part, c.path("name").asText(), c.path("group").asText(""),
                            c.path("repairable").asBoolean(true),
                            c.path("partMinVnd").asLong(), c.path("partMaxVnd").asLong(),
                            c.path("laborMinVnd").asLong(), c.path("laborMaxVnd").asLong(),
                            c.path("paintMinVnd").asLong(), c.path("paintMaxVnd").asLong()));
                }
            }
            log.info("Da nap bang gia chi tiet {}: {} chi tiet", resource, out.size());
        } catch (Exception e) {
            log.warn("Khong doc duoc {}: {}", resource, e.getMessage());
        }
        return out;
    }

    /** Khoi van ban bang gia chi tiet de chen vao System Prompt. */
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
                        block = buildPromptBlock(false);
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
                    block = buildPromptBlock(true);
                    promptBlockLuxury = block;
                }
            }
        }
        return block;
    }

    private String buildPromptBlock(boolean luxury) {
        List<ComponentRow> all = rows(luxury);
        if (all.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(luxury
                ? "BẢNG GIÁ THEO CHI TIẾT CẤU THÀNH (XE SANG, VND, chưa VAT, giá gara ngoài). Chi tiết nào chưa có giá xe sang thật thì bảng đang để giá phổ thông — vẫn định giá theo khoảng đó và ghi note 'chưa có giá xe sang thật, cần báo giá hãng'. Giá tại đại lý chính hãng xe sang cao hơn nhiều lần (VD hóa đơn Mercedes S400 260 triệu) — nếu hư hại thuộc nhóm đèn LED/laser, vỏ cửa, tapi xe sang thì đặt requiresHumanReview = true. "
                : "BẢNG GIÁ THEO CHI TIẾT CẤU THÀNH (xe phổ thông, VND, chưa VAT). ")
                .append("Mỗi vết hư phải liệt kê các CHI TIẾT bị hư trong bộ phận đó, mỗi chi tiết quyết SỬA hoặc THAY và định giá 3 khoản: phụ tùng + công + sơn:\n");
        String currentPart = null;
        for (ComponentRow r : all) {
            if (!r.part().equals(currentPart)) {
                currentPart = r.part();
                sb.append("- ").append(currentPart).append(":\n");
            }
            sb.append("  + ").append(r.name())
                    .append(r.repairable() ? " [sửa được]" : " [chỉ thay]");
            if (r.partMax() > 0) sb.append(" phụ tùng ").append(VND.format(r.partMin())).append("-").append(VND.format(r.partMax()));
            else sb.append(" phụ tùng: chưa có giá công khai (để 0, ghi cần báo giá hãng)");
            if (r.laborMax() > 0) sb.append(", công ").append(VND.format(r.laborMin())).append("-").append(VND.format(r.laborMax()));
            if (r.paintMax() > 0) sb.append(", sơn mặt ngoài ").append(VND.format(r.paintMin())).append("-").append(VND.format(r.paintMax()));
            sb.append("\n");
        }
        sb.append("QUY TẮC SỬA/THAY TỪNG CHI TIẾT: vỏ kim loại biến dạng dưới 30-40% chưa gãy gân/rách tôn -> SỬA (gò + sơn); ")
                .append("nhựa, kính, gioăng, phe cài vỡ/rách -> THAY MỚI; chi phí sửa vượt 50% giá thay mới của chi tiết -> THAY; ")
                .append("thanh gia cường/khung xương đã cong -> THAY. Chi tiết ẩn (dây điện, cảm biến, xốp cản, xà ngang nóc) không thấy trong ảnh -> KHÔNG tính tiền, chỉ ghi vào indirectNote là cần tháo kiểm tra trực tiếp.\n");
        sb.append("QUY TẮC SƠN: sửa -> sơn mặt ngoài; thay mới panel kim loại (cửa/capo/cốp/tai/nóc) -> sơn cả mặt trong + mặt ngoài, tiền sơn gấp ")
                .append(String.format(Locale.ROOT, "%.1f", replacePanelFactor)).append(" lần sơn mặt ngoài. ")
                .append("Màu khó 2 lớp (kim loại) -> cộng sơn lan panel kề bằng ")
                .append(Math.round(blendFactor * 100)).append("% tiền sơn mặt ngoài của panel chính; màu 3 lớp (trắng ngọc trai, đỏ pha lê) -> sơn lan bằng ")
                .append(Math.round(triCoatBlendFactor * 100)).append("% (chuẩn CCC/Mitchell). Ghi sơn lan thành 1 chi tiết riêng tên \"Sơn lan panel kề (màu khó)\". ")
                .append("Sơn mờ (matte) không sơn dặm cục bộ được -> luôn sơn lại toàn panel.\n");
        sb.append("CHI TIẾT BẮT BUỘC THAY MỚI THEO CHUẨN HÃNG (OEM): clips/phe cài, bu-lông siết góc, keo dán kính và gioăng dán là đồ dùng 1 lần — tháo ra là thay; ")
                .append("vỏ cản trong vòng 25cm quanh cảm biến điểm mù/radar KHÔNG được sửa/bả/sơn -> thay vỏ cản; thép UHSS kết cấu biến dạng -> thay, không nắn/gia nhiệt.\n");
        sb.append("THIỆT HẠI GIÁN TIẾP (ghi vào indirectNote, KHÔNG tính vào tiền bồi thường): mất zin/mất keo chỉ nguyên bản, hư ẩn cần tháo kiểm tra, thời gian nằm xưởng ước tính (repairDays: sơn dặm 1 ngày, gò+sơn 1 chi tiết 1-2 ngày, thay panel + sơn 2-4 ngày, nhiều panel 5-7 ngày, khung 1-3 tuần).\n");
        return sb.toString();
    }

    /** Tim chi tiet trong bang theo bo phan chuan + ten AI goi (so token da bo dau). */
    public ComponentRow findComponent(String canonicalPart, String aiComponentName) {
        return findComponent(canonicalPart, aiComponentName, false);
    }

    public ComponentRow findComponent(String canonicalPart, String aiComponentName, boolean luxury) {
        if (aiComponentName == null || aiComponentName.isBlank()) return null;
        String norm = normalize(aiComponentName);
        ComponentRow best = null;
        int bestScore = 0;
        for (ComponentRow r : rows(luxury)) {
            if (canonicalPart != null && !r.part().equals(canonicalPart)) continue;
            String rn = normalize(r.name());
            int score = 0;
            for (String tok : rn.split(" ")) {
                if (tok.length() >= 3 && norm.contains(tok)) score++;
            }
            if (norm.contains(rn) || rn.contains(norm)) score += 3;
            if (score > bestScore) { bestScore = score; best = r; }
        }
        return bestScore >= 1 ? best : null;
    }

    /**
     * Chot 3 khoan cua 1 chi tiet ve nac min/giua/max cua bang.
     * action = "SUA" -> phu tung = 0. action = "THAY" + panel kim loai -> son x he so.
     * Tra ve {part, labor, paint} da chot; khong tim thay chi tiet -> tra {0, 0, 0}
     * (KHOA GIA 08/12/2026: khong bao gio tra nguyen gia AI nua).
     */
    public long[] snapComponent(String canonicalPart, String aiComponentName, String action,
                                long part, long labor, long paint) {
        return snapComponent(canonicalPart, aiComponentName, action, part, labor, paint, false);
    }

    public long[] snapComponent(String canonicalPart, String aiComponentName, String action,
                                long part, long labor, long paint, boolean luxury) {
        ComponentRow r = findComponent(canonicalPart, aiComponentName, luxury);
        if (r == null) return new long[]{0, 0, 0};
        boolean replace = "THAY".equalsIgnoreCase(action == null ? "" : action.trim());
        long p = replace ? snap(part, r.partMin(), r.partMax()) : 0;
        long l = snap(labor, r.laborMin(), r.laborMax());
        long paintMin = r.paintMin(), paintMax = r.paintMax();
        if (replace && PANEL_COMPONENTS.contains(r.name())) {
            paintMin = Math.round(paintMin * replacePanelFactor);
            paintMax = Math.round(paintMax * replacePanelFactor);
        }
        long s = snap(paint, paintMin, paintMax);
        return new long[]{p, l, s};
    }

    /** Chi tiet co trong bang gia chi tiet khong (de ben goi kiem tra truoc khi chot tien). */
    public boolean hasComponent(String canonicalPart, String aiComponentName, boolean luxury) {
        return findComponent(canonicalPart, aiComponentName, luxury) != null;
    }

    /**
     * Chot 3 khoan cua 1 chi tiet theo NAC AI chon (tier: 0 = min, 1 = giua, 2 = max),
     * khong can gia AI: phu tung = 0 khi SUA; panel kim loai THAY thi son x he so.
     * Khong tim thay chi tiet -> {0, 0, 0}. Khoang nao max <= 0 (chua co gia cong khai) -> 0.
     */
    public long[] snapComponent(String canonicalPart, String aiComponentName, String action,
                                int tier, boolean luxury) {
        ComponentRow r = findComponent(canonicalPart, aiComponentName, luxury);
        if (r == null) return new long[]{0, 0, 0};
        boolean replace = "THAY".equalsIgnoreCase(action == null ? "" : action.trim());
        int t = Math.max(0, Math.min(2, tier));
        long p = replace ? rung(t, r.partMin(), r.partMax()) : 0;
        long paintMin = r.paintMin(), paintMax = r.paintMax();
        if (replace && PANEL_COMPONENTS.contains(r.name())) {
            paintMin = Math.round(paintMin * replacePanelFactor);
            paintMax = Math.round(paintMax * replacePanelFactor);
        }
        long l = rung(t, r.laborMin(), r.laborMax());
        long s = rung(t, paintMin, paintMax);
        return new long[]{p, l, s};
    }

    /** Nac gia theo tier: 0 = min, 1 = giua, 2 = max; khoang khong co gia (max <= 0) -> 0. */
    private static long rung(int tier, long min, long max) {
        if (max <= 0) return 0;
        long mid = (min + max) / 2;
        return tier == 0 ? min : tier == 2 ? max : mid;
    }

    /** Khoang tong (min, max) cua 1 chi tiet theo action - dung cho nac min cua vet thieu so. */
    public long[] totalRange(String canonicalPart, String aiComponentName, String action) {
        return totalRange(canonicalPart, aiComponentName, action, false);
    }

    public long[] totalRange(String canonicalPart, String aiComponentName, String action, boolean luxury) {
        ComponentRow r = findComponent(canonicalPart, aiComponentName, luxury);
        if (r == null) return null;
        boolean replace = "THAY".equalsIgnoreCase(action == null ? "" : action.trim());
        long paintMin = r.paintMin(), paintMax = r.paintMax();
        if (replace && PANEL_COMPONENTS.contains(r.name())) {
            paintMin = Math.round(paintMin * replacePanelFactor);
            paintMax = Math.round(paintMax * replacePanelFactor);
        }
        long min = (replace ? r.partMin() : 0) + r.laborMin() + paintMin;
        long max = (replace ? r.partMax() : 0) + r.laborMax() + paintMax;
        return new long[]{min, max};
    }

    private static long snap(long value, long min, long max) {
        if (max <= 0) return Math.max(0, value);
        long mid = (min + max) / 2;
        long best = min;
        long bestDist = Math.abs(value - best);
        for (long a : new long[]{mid, max}) {
            long d = Math.abs(value - a);
            if (d < bestDist) { bestDist = d; best = a; }
        }
        return best;
    }

    static String normalize(String s) {
        String n = s.replace('đ', 'd').replace('Đ', 'd');
        n = Normalizer.normalize(n, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll(" +", " ").trim();
    }
}
