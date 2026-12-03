package com.aimotor.claim.service;

import com.aimotor.claim.dto.GeminiAssessmentResult;
import com.aimotor.claim.model.AppConfig;
import com.aimotor.claim.model.CustomerVehicle;
import com.aimotor.claim.model.ReferenceDamage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Goi Google Gemini API (multimodal, nhieu anh trong 1 request) de tham dinh
 * thiet hai theo kieu Visual Few-Shot Comparison: anh mau du tru + anh goc
 * cua xe + anh khach gui, ep tra ve application/json theo responseSchema.
 */
@Service
public class GeminiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    // So lan chay kiem chung moi ho so (02/12/2026: tang 3 -> 5; 03/12/2026:
    // tang 5 -> 9 theo yeu cau chay nhieu lan de kiem vet hu hai chuan hon —
    // da so can 5/9, trung vi gia on dinh hon; chay song song nen thoi gian
    // cho gan nhu khong doi, chi phi API tang ~80% so voi 5 lan).
    private static final int ASSESS_RUNS = 9;

    // Pool rieng cho cac lan chay kiem chung chay SONG SONG (01/12/2026):
    // moi lan chay la 1 request Gemini doc lap voi cung du lieu vao. Toi da 10
    // request dong thoi (1 ho so x 9 lan chay; ho so thu 2 chay cung luc se
    // xep hang cho luot).
    private final ExecutorService assessRunPool = Executors.newFixedThreadPool(10, r -> {
        Thread t = new Thread(r, "gemini-assess-run");
        t.setDaemon(true);
        return t;
    });
    private final AppConfigService appConfigService;
    private final PriceTableService priceTableService;
    private final ComponentTableService componentTableService;

    @Value("${gemini.api.key:}")
    private String apiKeyProperty;

    @Value("${gemini.model:gemini-3.8-flash}")
    private String modelProperty;

    @Value("${gemini.api.base-url:https://generativelanguage.googleapis.com/v1beta/models}")
    private String apiBaseUrl;

    public GeminiService(ObjectMapper objectMapper, AppConfigService appConfigService,
                         PriceTableService priceTableService, ComponentTableService componentTableService) {
        this.objectMapper = objectMapper;
        this.appConfigService = appConfigService;
        this.priceTableService = priceTableService;
        this.componentTableService = componentTableService;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(60_000);
        factory.setReadTimeout(180_000);
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    public String resolveApiKey() {
        return appConfigService.find()
                .map(AppConfig::getApiKey)
                .filter(k -> k != null && !k.isBlank())
                .orElse(apiKeyProperty);
    }

    public String resolveModel() {
        return appConfigService.find()
                .map(AppConfig::getModel)
                .filter(m -> m != null && !m.isBlank())
                .orElse(modelProperty);
    }

    /** 1 anh mau ke`m nhan de Gemini doi chieu. */
    public record ReferencePayload(ReferenceDamage reference, String base64Jpeg) {
    }

    /**
     * Goi Gemini tham dinh theo luong kiem chung chat che (de giam sai so giua cac lan chay):
     * chay 5 lan o nhiet do 0 voi cung 1 bo anh + prompt, bo phieu theo tung vet + gia trung vi,
     * chot gia tung vet ve nac gan nhat cua bang gia (min/giua/max). Gia van len xuong theo
     * muc do hu hai that, chi khong cho chon so le giua cac nac nua.
     *
     * @param vehicle      ho so xe goc (de doi chieu mau/loai xe)
     * @param references   anh mau du tru (da resize + Base64)
     * @param baselineBase64 anh goc cua xe luc mua bao hiem (co the rong)
     * @param customerBase64 anh khach gui (da resize + Base64)
     * @param blurryHints  canh bao anh mo tu backend, VD: "Ảnh khách 2 có dấu hiệu mờ"
     * @param customerNote mo ta them cua khach ve vu viec (co the rong)
     */
    public GeminiAssessmentResult assess(CustomerVehicle vehicle,
                                         List<ReferencePayload> references,
                                         List<String> baselineBase64,
                                         List<String> customerBase64,
                                         List<String> blurryHints,
                                         String customerNote) {
        boolean luxury = VehicleSegment.isLuxury(vehicle);
        // Cac lan chay kiem chung chay SONG SONG (truoc day chay noi tiep):
        // moi lan la 1 request doc lap, nhan cung du lieu vao, khong nhin thay
        // nhau -> bo phieu + trung vi on dinh hon, thoi gian cho ~1 lan chay.
        List<CompletableFuture<GeminiAssessmentResult>> futures = new ArrayList<>();
        for (int i = 0; i < ASSESS_RUNS; i++) {
            final int runNo = i + 1;
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return assessOnce(vehicle, references, baselineBase64, customerBase64, blurryHints, customerNote, luxury);
                } catch (GeminiException e) {
                    log.warn("Lan chay kiem chung {} that bai: {}", runNo, e.getMessage());
                    throw e;
                }
            }, assessRunPool));
        }
        List<GeminiAssessmentResult> runs = new ArrayList<>();
        GeminiException lastError = null;
        for (CompletableFuture<GeminiAssessmentResult> f : futures) {
            try {
                runs.add(f.join());
            } catch (CompletionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof GeminiException ge) {
                    lastError = ge;
                } else if (cause instanceof RuntimeException re) {
                    throw re;
                } else {
                    throw e;
                }
            }
        }
        if (runs.isEmpty()) {
            throw lastError != null ? lastError : new GeminiException("Gemini không trả về kết quả.");
        }
        return mergeConsensus(runs, luxury);
    }

    /**
     * Hop nhat cac lan chay thanh 1 ket qua bang BO PHIEU THEO TUNG VET 2 TANG
     * (khong lay nguyen 1 lan chay o giua nua, cung KHONG loai vet nao):
     * gop vet qua cac lan theo (bo phan chuan + ben); nhom du da so -> muc do
     * + nac gia theo da so; nhom thieu da so -> GIU LAI o nac min + gan co de
     * giam dinh vien xac nhan. Khong co lan OK nao -> lay trang thai nghiem
     * ngat nhat (REJECTED > NEEDS_MORE_INFO) kem cac van de da gom.
     */
    private GeminiAssessmentResult mergeConsensus(List<GeminiAssessmentResult> runs, boolean luxury) {
        List<GeminiAssessmentResult> okRuns = new ArrayList<>();
        for (GeminiAssessmentResult r : runs) {
            if ("OK".equals(statusOf(r))) okRuns.add(r);
        }
        if (okRuns.isEmpty()) {
            GeminiAssessmentResult strictest = runs.get(0);
            for (GeminiAssessmentResult r : runs) {
                if ("REJECTED".equals(statusOf(r))) { strictest = r; break; }
                if ("NEEDS_MORE_INFO".equals(statusOf(r))) strictest = r;
            }
            if (strictest.getValidation() == null) {
                GeminiAssessmentResult.Validation v = new GeminiAssessmentResult.Validation();
                v.setStatus("NEEDS_MORE_INFO");
                v.setIssues(List.of("Không nhận được kết quả hợp lệ từ AI."));
                strictest.setValidation(v);
            }
            GeminiAssessmentResult out = new GeminiAssessmentResult();
            out.setValidation(strictest.getValidation());
            out.setAssessmentSummary(strictest.getAssessmentSummary());
            out.setDamages(List.of());
            out.setTotalCompensationVnd(0);
            out.setRequiresHumanReview(false);
            out.setHumanReviewReason(strictest.getHumanReviewReason());
            out.setConsensusNote("Đã chạy kiểm chứng " + runs.size() + "/" + ASSESS_RUNS + " lần ở nhiệt độ 0, không lần nào đủ điều kiện thẩm định.");
            return out;
        }
        int n = okRuns.size();
        int need = n / 2 + 1; // da so tuyet doi: 5 lan -> can 3, 4 lan -> can 3, 3 lan -> can 2, 2 lan -> can 2, 1 lan -> can 1
        // Gop vet theo (bo phan chuan + ben): moi lan chay dong gop toi da 1 vet/nhom
        // (cung nhom 2 vet thi giu vet co do ro cao hon).
        Map<String, List<GeminiAssessmentResult.Damage>> groups = new LinkedHashMap<>();
        for (GeminiAssessmentResult r : okRuns) {
            if (r.getDamages() == null) continue;
            Map<String, GeminiAssessmentResult.Damage> bestInRun = new LinkedHashMap<>();
            for (GeminiAssessmentResult.Damage d : r.getDamages()) {
                if (d == null || d.getPartName() == null || d.getPartName().isBlank()) continue;
                String key = priceTableService.groupKey(d.getPartName());
                GeminiAssessmentResult.Damage cur = bestInRun.get(key);
                if (cur == null || d.getConfidenceScore() > cur.getConfidenceScore()) bestInRun.put(key, d);
            }
            for (Map.Entry<String, GeminiAssessmentResult.Damage> e : bestInRun.entrySet()) {
                groups.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
            }
        }
        // Bo phieu tung nhom theo 2 tang: nhom du da so -> muc do + nac gia theo da so;
        // nhom thieu da so (vet khong chac chan) -> GIU LAI (khong loai) nhung chi lay
        // nac min + gan co de giam dinh vien xac nhan — khong vet nao bi mat khoi tong.
        List<GeminiAssessmentResult.Damage> voted = new ArrayList<>();
        List<String> uncertain = new ArrayList<>();
        int confidentCount = 0;
        long total = 0;
        for (Map.Entry<String, List<GeminiAssessmentResult.Damage>> e : groups.entrySet()) {
            List<GeminiAssessmentResult.Damage> g = e.getValue();
            boolean confident = g.size() >= need;
            if (confident) confidentCount++;
            // Muc do: trung vi thap (VD [2,3] -> 2, [1,2,3] -> 2).
            List<Integer> sevs = new ArrayList<>();
            for (GeminiAssessmentResult.Damage d : g) sevs.add(d.getSeverityLevel());
            sevs.sort(Integer::compareTo);
            int votedSev = sevs.get((sevs.size() - 1) / 2);
            // Phan tram hu hai: trung vi thap cua nhom (bo qua 0 = AI khong tra),
            // kep vao dai cua muc do da chot de nhat quan (M1: 1-35, M2: 36-65, M3: 66-100).
            List<Integer> pcts = new ArrayList<>();
            for (GeminiAssessmentResult.Damage d : g) {
                if (d.getDamagePercent() > 0) pcts.add(d.getDamagePercent());
            }
            pcts.sort(Integer::compareTo);
            int rawPct = pcts.isEmpty() ? 0 : pcts.get((pcts.size() - 1) / 2);
            // Hu nang toi muc khong con thay tinh trang bo phan (>= 90%): tinh luon
            // tien THAY MOI — ep Muc 3 (gia lay nac max o duoi). SIET CHAT (03/12):
            // chi tinh destroyed khi vet du da so (confident) VA da so lan thay
            // deu >= 90% — 1 lan thay o 95% khong duoc ep gia len nac max.
            long destroyedVotes = pcts.stream().filter(p -> p >= 90).count();
            boolean destroyed = confident && destroyedVotes >= need;
            if (destroyed) votedSev = 3;
            int votedPct = clampPercentToBand(pcts.isEmpty() ? bandMidPercent(votedSev) : rawPct, votedSev);
            // Gia trung vi cua vet: gom gia tung lan chay (co chi tiet thi tong chi
            // tiet cua lan do, khong thi gia AI uoc tinh), lay trung vi de lam muot
            // cac lan lat muc do / lat gia — giam chenh lech tong tien giua cac lan
            // tham dinh. Gia cuoi cung van chot ve nac bang gia gan nhat.
            List<Long> runPrices = new ArrayList<>();
            for (GeminiAssessmentResult.Damage d : g) {
                long p = 0;
                if (d.getComponents() != null) {
                    for (GeminiAssessmentResult.Component c : d.getComponents()) {
                        if (c != null) p += Math.max(0, c.getPartCostVnd()) + Math.max(0, c.getLaborCostVnd()) + Math.max(0, c.getPaintCostVnd());
                    }
                }
                if (p <= 0) p = Math.max(0, d.getEstimatedCostVnd());
                if (p > 0) runPrices.add(p);
            }
            long medianPrice = median(runPrices);
            // Vet dai dien: do ro cao nhat; do ro lay trung binh nhom.
            GeminiAssessmentResult.Damage rep = g.get(0);
            double confSum = 0;
            for (GeminiAssessmentResult.Damage d : g) {
                confSum += d.getConfidenceScore();
                if (d.getConfidenceScore() > rep.getConfidenceScore()) rep = d;
            }
            long price;
            String anchorNote = "";
            long[] anchors = priceTableService.anchorsFor(rep.getPartName(), votedSev, luxury);
            if (confident) {
                if (destroyed && anchors != null) {
                    price = anchors[2];
                    anchorNote = " — Hư nặng không còn thấy tình trạng bộ phận (" + votedPct + "%), tính luôn tiền thay mới (nấc max).";
                } else if (anchors != null && medianPrice > 0) {
                    int idx = nearestAnchorIndex(rep.getPartName(), votedSev, medianPrice, luxury);
                    price = anchors[idx];
                    anchorNote = " — Chốt nấc " + anchorName(idx) + " theo giá trung vị " + String.format("%,d", medianPrice) + " đ của " + g.size() + "/" + n + " lần chạy.";
                } else {
                    price = rep.getEstimatedCostVnd();
                }
            } else {
                uncertain.add(rep.getPartName() + " (chỉ " + g.size() + "/" + n + " lần thấy)");
                if (anchors != null) {
                    price = anchors[0];
                    anchorNote = " — Chỉ xuất hiện ở " + g.size() + "/" + n + " lần chạy, giữ lại ở nấc min, cần giám định viên xác nhận.";
                } else {
                    price = rep.getEstimatedCostVnd();
                    anchorNote = " — Chỉ xuất hiện ở " + g.size() + "/" + n + " lần chạy, cần giám định viên xác nhận.";
                }
            }
            // Bo phieu tung CHI TIET trong vet (gop theo ten qua cac lan chay, chot nac
            // tung khoan phu tung/cong/son). Co chi tiet -> gia vet = tong chi tiet;
            // hu nang >=90% thi gia vet khong thap hon nac max thay moi cua bo phan.
            List<GeminiAssessmentResult.Component> mergedComps = mergeComponents(g, rep.getPartName(), confident, luxury);
            long compSum = 0;
            for (GeminiAssessmentResult.Component c : mergedComps) {
                compSum += c.getPartCostVnd() + c.getLaborCostVnd() + c.getPaintCostVnd();
            }
            // SIET CHAT (03/12): vet thieu so (khong du da so) GIU NGUYEN nac min
            // da chot o tren — khong de tong chi tiet ghi de, khong bao gio len nac
            // max. Chi vet du da so moi lay gia theo tong chi tiet (destroyed thi
            // khong thap hon nac max thay moi).
            if (confident && compSum > 0) {
                price = destroyed && anchors != null ? Math.max(compSum, anchors[2]) : compSum;
            }
            List<Integer> days = new ArrayList<>();
            for (GeminiAssessmentResult.Damage d : g) {
                if (d.getRepairDays() > 0) days.add(d.getRepairDays());
            }
            days.sort(Integer::compareTo);
            int votedDays = days.isEmpty() ? 0 : days.get((days.size() - 1) / 2);
            GeminiAssessmentResult.Damage out = new GeminiAssessmentResult.Damage();
            out.setPartName(rep.getPartName());
            out.setObservedCondition(rep.getObservedCondition());
            out.setMatchedReferenceId(rep.getMatchedReferenceId());
            out.setReferenceComparisonNote((rep.getReferenceComparisonNote() == null ? "" : rep.getReferenceComparisonNote()) + anchorNote);
            out.setSeverityLevel(votedSev);
            out.setDamagePercent(votedPct);
            out.setComponents(mergedComps);
            out.setIndirectNote(rep.getIndirectNote());
            out.setRepairDays(votedDays);
            out.setEstimatedCostVnd(price);
            out.setConfidenceScore(confSum / g.size());
            voted.add(out);
            total += price;
        }
        okRuns.sort(Comparator.comparingLong(GeminiAssessmentResult::getTotalCompensationVnd));
        GeminiAssessmentResult chosen = okRuns.get((okRuns.size() - 1) / 2);
        boolean weak = okRuns.size() * 2 <= runs.size();
        chosen.setDamages(voted);
        chosen.setTotalCompensationVnd(total);
        if (weak) {
            chosen.setRequiresHumanReview(true);
            String reason = "Chỉ " + okRuns.size() + "/" + runs.size() + " lần chạy kiểm chứng cho kết quả OK — cần giám định viên xem lại.";
            chosen.setHumanReviewReason(chosen.getHumanReviewReason() == null || chosen.getHumanReviewReason().isBlank()
                    ? reason : chosen.getHumanReviewReason() + " " + reason);
        }
        if (!uncertain.isEmpty()) {
            chosen.setRequiresHumanReview(true);
            String reason = "Có " + uncertain.size() + " vết chưa chắc chắn, chỉ xuất hiện ở thiểu số lần chạy (" + String.join("; ", uncertain) + ") — đã giữ lại ở nấc min, cần giám định viên xác nhận có phải thiệt hại thật không.";
            chosen.setHumanReviewReason(chosen.getHumanReviewReason() == null || chosen.getHumanReviewReason().isBlank()
                    ? reason : chosen.getHumanReviewReason() + " " + reason);
        }
        List<Long> totals = new ArrayList<>();
        for (GeminiAssessmentResult r : okRuns) totals.add(r.getTotalCompensationVnd());
        totals.sort(Long::compareTo);
        StringBuilder note = new StringBuilder("Đã chạy thẩm định " + runs.size() + " lần ở nhiệt độ 0, bỏ phiếu theo từng vết + giá từng vết lấy trung vị các lần chạy (vết đủ " + need + "/" + n + " lần thì giá theo trung vị; vết chỉ thiểu số lần thấy vẫn giữ lại ở nấc min để giám định viên xác nhận; tổng các lần OK: ");
        for (int i = 0; i < totals.size(); i++) {
            if (i > 0) note.append(" / ");
            note.append(String.format("%,d", totals.get(i))).append(" đ");
        }
        note.append("; tổng chốt: ").append(String.format("%,d", total)).append(" đ (").append(confidentCount).append(" vết đồng thuận");
        if (!uncertain.isEmpty()) note.append(", ").append(uncertain.size()).append(" vết chưa chắc chắn giữ ở nấc min");
        note.append(").");
        chosen.setConsensusNote(note.toString());
        return chosen;
    }

    /**
     * Gop cac chi tiet cau thanh cua 1 nhom vet qua cac lan chay: nhom theo ten
     * (da bo dau), action theo da so (THAY thang khi hoa), moi khoan lay trung vi
     * thap roi chot nac theo bang gia chi tiet. Vet du da so -> chot theo gia tri
     * da bo phieu; vet thieu da so -> chot voi gia 0 de roi ve nac min.
     */
    private List<GeminiAssessmentResult.Component> mergeComponents(
            List<GeminiAssessmentResult.Damage> group, String partName, boolean confident, boolean luxury) {
        String canon = priceTableService.canonicalPart(partName);
        Map<String, List<GeminiAssessmentResult.Component>> byName = new LinkedHashMap<>();
        for (GeminiAssessmentResult.Damage d : group) {
            if (d.getComponents() == null) continue;
            for (GeminiAssessmentResult.Component c : d.getComponents()) {
                if (c == null || c.getName() == null || c.getName().isBlank()) continue;
                byName.computeIfAbsent(ComponentTableService.normalize(c.getName()), k -> new ArrayList<>()).add(c);
            }
        }
        List<GeminiAssessmentResult.Component> out = new ArrayList<>();
        for (List<GeminiAssessmentResult.Component> cs : byName.values()) {
            int thayCount = 0;
            List<Long> parts = new ArrayList<>(), labors = new ArrayList<>(), paints = new ArrayList<>();
            for (GeminiAssessmentResult.Component c : cs) {
                if ("THAY".equalsIgnoreCase(c.getAction() == null ? "" : c.getAction().trim())) thayCount++;
                parts.add(Math.max(0, c.getPartCostVnd()));
                labors.add(Math.max(0, c.getLaborCostVnd()));
                paints.add(Math.max(0, c.getPaintCostVnd()));
            }
            String action = thayCount * 2 >= cs.size() ? "THAY" : "SUA";
            long part = confident ? median(parts) : 0;
            long labor = confident ? median(labors) : 0;
            long paint = confident ? median(paints) : 0;
            long[] snapped = componentTableService.snapComponent(canon, cs.get(0).getName(), action, part, labor, paint, luxury);
            GeminiAssessmentResult.Component merged = new GeminiAssessmentResult.Component();
            merged.setName(cs.get(0).getName());
            merged.setAction(action);
            merged.setPartCostVnd(snapped[0]);
            merged.setLaborCostVnd(snapped[1]);
            merged.setPaintCostVnd(snapped[2]);
            merged.setNote(cs.get(0).getNote());
            out.add(merged);
        }
        return out;
    }

    /** Trung vi (so chan thi lay trung binh 2 so giua, lam tron) — lam muot gia giua cac lan chay. */
    private static long median(List<Long> values) {
        if (values.isEmpty()) return 0;
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compareTo);
        int mid = sorted.size() / 2;
        if (sorted.size() % 2 == 1) return sorted.get(mid);
        return Math.round((sorted.get(mid - 1) + sorted.get(mid)) / 2.0);
    }

    /** Chi so nac gan nhat (0=min, 1=giua, 2=max) cua gia theo o (bo phan x muc do); khong co o -> -1. */
    private int nearestAnchorIndex(String partName, int severityLevel, long price, boolean luxury) {
        long[] anchors = priceTableService.anchorsFor(partName, severityLevel, luxury);
        if (anchors == null || price <= 0) return -1;
        int best = 0;
        long bestDist = Math.abs(price - anchors[0]);
        for (int i = 1; i < anchors.length; i++) {
            long d = Math.abs(price - anchors[i]);
            if (d < bestDist) { bestDist = d; best = i; }
        }
        return best;
    }

    private static String anchorName(int idx) {
        return idx == 0 ? "min" : idx == 2 ? "max" : "giữa";
    }

    /** Phan tram giua dai cua tung muc do (khi AI khong tra damagePercent). */
    private static int bandMidPercent(int severityLevel) {
        return switch (severityLevel) {
            case 1 -> 20;
            case 3 -> 85;
            default -> 50;
        };
    }

    /** Kep phan tram hu hai vao dai cua muc do: M1 1-35, M2 36-65, M3 66-100. */
    private static int clampPercentToBand(int pct, int severityLevel) {
        return switch (severityLevel) {
            case 1 -> Math.max(1, Math.min(35, pct));
            case 3 -> Math.max(66, Math.min(100, pct));
            default -> Math.max(36, Math.min(65, pct));
        };
    }

    private static String statusOf(GeminiAssessmentResult r) {
        return r.getValidation() == null ? null : r.getValidation().getStatus();
    }

    /**
     * 1 lan goi Gemini tham dinh duy nhat (phuc vu luong kiem chung nhieu lan o assess()).
     *
     * @param vehicle      ho so xe goc (de doi chieu mau/loai xe)
     * @param references   anh mau du tru (da resize + Base64)
     * @param baselineBase64 anh goc cua xe luc mua bao hiem (co the rong)
     * @param customerBase64 anh khach gui (da resize + Base64)
     * @param blurryHints  canh bao anh mo tu backend, VD: "Ảnh khách 2 có dấu hiệu mờ"
     * @param customerNote mo ta them cua khach ve vu viec (co the rong)
     */
    private GeminiAssessmentResult assessOnce(CustomerVehicle vehicle,
                                         List<ReferencePayload> references,
                                         List<String> baselineBase64,
                                         List<String> customerBase64,
                                         List<String> blurryHints,
                                         String customerNote,
                                         boolean luxury) {
        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Chưa cấu hình Gemini API key. "
                    + "Đặt biến môi trường GEMINI_API_KEY hoặc nhập key ở tab Cài đặt.");
        }
        String model = resolveModel();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("system_instruction", Map.of("parts", List.of(
                Map.of("text", buildSystemPrompt(vehicle, blurryHints, luxury)))));
        body.put("contents", List.of(Map.of("parts", buildParts(references, baselineBase64, customerBase64, customerNote))));
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", 0);
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("responseSchema", buildResponseSchema());
        body.put("generationConfig", generationConfig);

        String url = apiBaseUrl + "/" + model + ":generateContent";
        String raw;
        try {
            // Doc dang byte[] thay vi String: Gemini hoac proxy giua duong co the tra ve
            // Content-Type la (VD: application/octet-stream) ma StringHttpMessageConverter
            // khong doc duoc -> loi "Error while extracting response..." kho hieu.
            byte[] bytes = restClient.post()
                    .uri(url)
                    .header("x-goog-api-key", apiKey)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
            raw = bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
        } catch (RestClientResponseException e) {
            log.error("Gemini API loi {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new GeminiException("Gemini API trả lời " + e.getStatusCode()
                    + ". Kiểm tra API key / model / hạn mức. Chi tiết: " + e.getResponseBodyAsString(), e);
        } catch (RestClientException e) {
            // Loi mang / timeout / phan hoi la: ghi log de doan nguyen nhan that.
            log.error("Khong goi duoc Gemini API: {}", e.getMessage());
            throw new GeminiException("Không gọi được Gemini API (" + e.getMessage()
                    + "). Kiểm tra mạng, API key và thử lại.", e);
        }
        if (raw == null || raw.isBlank()) {
            throw new GeminiException("Gemini trả về phản hồi rỗng.");
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode error = root.get("error");
            if (error != null) {
                throw new GeminiException("Gemini API báo lỗi: " + error.path("message").asText());
            }
            String text = root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText(null);
            if (text == null || text.isBlank()) {
                throw new GeminiException("Gemini không trả về nội dung đánh giá.");
            }
            String json = stripCodeFences(text);
            return objectMapper.readValue(json, GeminiAssessmentResult.class);
        } catch (GeminiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Khong phan tich duoc JSON tu Gemini: {}", raw, e);
            throw new GeminiException("Không phân tích được kết quả JSON từ Gemini.", e);
        }
    }

    /** Ket qua goi y gia cho 1 anh mau moi dua tren anh mau cu da co gia chuan. */
    public record PriceSuggestion(String matchedReferenceId, String partName, int severityLevel,
                                  long suggestedPriceVnd, double confidenceScore, String reason) {
    }

    /**
     * Goi y gia chuan cho 1 anh mau moi: Gemini so anh moi voi kho anh mau cu
     * (chi anh da co gia chuan) va chon mau tuong duong nhat ve bo phan + loai
     * hu hai + muc do. Khong co mau tuong duong -> matchedReferenceId rong,
     * suggestedPriceVnd = 0, KHONG doan gia.
     */
    public PriceSuggestion suggestPrice(String newImageBase64, List<ReferencePayload> references) {
        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Chưa cấu hình Gemini API key. "
                    + "Đặt biến môi trường GEMINI_API_KEY hoặc nhập key ở tab Cài đặt.");
        }
        if (references == null || references.isEmpty()) {
            throw new IllegalStateException("Chưa có ảnh mẫu cũ nào có giá chuẩn để đối chiếu.");
        }
        String model = resolveModel();

        Map<String, Object> body = new LinkedHashMap<>();
        String suggestInstruction = "Bạn là chuyên gia định giá sửa chữa xe. Cho 1 ẢNH MỚI (chưa có giá) và KHO ẢNH MẪU CŨ đã có giá chuẩn, "
                + "hãy tìm ảnh mẫu giống nhất về bộ phận + loại hư hại + mức độ. Trả lời HOÀN TOÀN bằng tiếng Việt có dấu, "
                + "chỉ theo đúng JSON schema đã cho.\n"
                + "BẢNG GIÁ THAM CHIẾU (căn cứ định giá, xe phổ thông, không theo hãng/model xe):\n"
                + priceTableService.formatForPrompt()
                + "Cách định giá: tìm ảnh mẫu giống nhất để xác định bộ phận + mức độ, rồi lấy giá từ BẢNG GIÁ trên (chỉ 1 trong 3 nấc: min/giữa/max của khoảng, theo nhẹ/trung bình/nặng trong mức độ đó). "
                + "Giá của ảnh mẫu cũ chỉ dùng để đối chiếu độ lớn, KHÔNG lấy trực tiếp. "
                + "Nếu không xác định được bộ phận/mức độ (ảnh mờ, không phải ô tô, khác hoàn toàn kho mẫu) thì trả matchedReferenceId = \"\", "
                + "suggestedPriceVnd = 0, confidenceScore = 0 và giải thích lý do. KHÔNG được đoán giá khi không có căn cứ. confidenceScore: 0.0-1.0.";
        body.put("system_instruction", Map.of("parts", List.of(Map.of("text", suggestInstruction))));
        List<Map<String, Object>> parts = new ArrayList<>();
        parts.add(Map.of("text", "KHO ẢNH MẪU CŨ (đã có giá chuẩn):"));
        for (ReferencePayload ref : references) {
            ReferenceDamage r = ref.reference();
            String label = String.format("[MẪU - %s - %s - Mức %d (%s) - Giá tham chiếu %,d VND] Mô tả: %s",
                    r.getReferenceId(), r.getPartName(), r.getSeverityLevel(),
                    r.getSeverityLabel(), r.getStandardPriceVnd(), r.getDescription());
            parts.add(Map.of("text", label));
            parts.add(Map.of("inline_data", Map.of("mime_type", "image/jpeg", "data", ref.base64Jpeg())));
        }
        parts.add(Map.of("text", "[ẢNH MỚI CẦN ĐỊNH GIÁ]"));
        parts.add(Map.of("inline_data", Map.of("mime_type", "image/jpeg", "data", newImageBase64)));
        body.put("contents", List.of(Map.of("parts", parts)));
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", 0);
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("responseSchema", buildSuggestionSchema());
        body.put("generationConfig", generationConfig);

        String url = apiBaseUrl + "/" + model + ":generateContent";
        String raw;
        try {
            // Doc dang byte[] thay vi String: Gemini hoac proxy giua duong co the tra ve
            // Content-Type la (VD: application/octet-stream) ma StringHttpMessageConverter
            // khong doc duoc -> loi "Error while extracting response..." kho hieu.
            byte[] bytes = restClient.post()
                    .uri(url)
                    .header("x-goog-api-key", apiKey)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
            raw = bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
        } catch (RestClientResponseException e) {
            log.error("Gemini API loi {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new GeminiException("Gemini API trả lời " + e.getStatusCode()
                    + ". Kiểm tra API key / model / hạn mức. Chi tiết: " + e.getResponseBodyAsString(), e);
        } catch (RestClientException e) {
            // Loi mang / timeout / phan hoi la: ghi log de doan nguyen nhan that.
            log.error("Khong goi duoc Gemini API: {}", e.getMessage());
            throw new GeminiException("Không gọi được Gemini API (" + e.getMessage()
                    + "). Kiểm tra mạng, API key và thử lại.", e);
        }
        if (raw == null || raw.isBlank()) {
            throw new GeminiException("Gemini trả về phản hồi rỗng.");
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode error = root.get("error");
            if (error != null) {
                throw new GeminiException("Gemini API báo lỗi: " + error.path("message").asText());
            }
            String text = root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText(null);
            if (text == null || text.isBlank()) {
                throw new GeminiException("Gemini không trả về nội dung gợi ý giá.");
            }
            PriceSuggestion suggestion = objectMapper.readValue(stripCodeFences(text), PriceSuggestion.class);
            if (suggestion.suggestedPriceVnd() > 0) {
                long snapped = priceTableService.snapToAnchor(
                        suggestion.partName(), suggestion.severityLevel(), suggestion.suggestedPriceVnd());
                suggestion = new PriceSuggestion(suggestion.matchedReferenceId(), suggestion.partName(),
                        suggestion.severityLevel(), snapped, suggestion.confidenceScore(), suggestion.reason());
            }
            return suggestion;
        } catch (GeminiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Khong phan tich duoc JSON goi y gia tu Gemini: {}", raw, e);
            throw new GeminiException("Không phân tích được kết quả JSON gợi ý giá từ Gemini.", e);
        }
    }

    /** 1 loi nho co san tren xe, AI phat hien khi quet anh goc luc mua bao hiem. */
    public record BaselineDefectItem(String partName, String description) {
    }

    /**
     * Ket qua quet anh goc luc mua bao hiem: doc bien so trong anh, kiem tra
     * cac anh co cung 1 xe khong, xe co khop thong tin da khai khong, va ghi
     * lai cac loi nho co san de luc tham dinh khong tinh tien cac loi cu.
     * (plateMatch va kiem tra hang xe do backend tu so sanh gia tri AI doc
     * duoc voi thong tin da nhap — khong de AI tu phan khop/sai.)
     */
    public record BaselineScanResult(boolean plateReadable, String plateDetected, boolean sameCar,
                                     boolean carMatchesInfo, String brandDetected,
                                     List<BaselineDefectItem> defects, String note) {
    }

    /**
     * Quet anh goc luc mua bao hiem (1 lan goi, nhiet do 0): xac minh bien so
     * trong anh + cung 1 xe + khop thong tin da khai, dong thoi ghi nhan cac
     * loi nho co san tren xe lam moc tinh trang ban dau.
     */
    public BaselineScanResult scanBaseline(String vehicleType, String color, String brand,
                                           String model, int year, List<String> baselineBase64) {
        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Chưa cấu hình Gemini API key. "
                    + "Đặt biến môi trường GEMINI_API_KEY hoặc nhập key ở tab Cài đặt.");
        }
        if (baselineBase64 == null || baselineBase64.isEmpty()) {
            throw new IllegalArgumentException("Chưa có ảnh gốc nào để quét. Hãy chụp ảnh toàn bộ xe lúc mua bảo hiểm.");
        }
        String modelName = resolveModel();

        StringBuilder declared = new StringBuilder("THÔNG TIN XE ĐÃ KHAI: loại xe ").append(vehicleType);
        if (brand != null && !brand.isBlank()) declared.append(", hãng ").append(brand);
        if (model != null && !model.isBlank()) declared.append(" ").append(model);
        if (year > 0) declared.append(", năm ").append(year);
        declared.append(", màu ").append(color).append(".");

        Map<String, Object> body = new LinkedHashMap<>();
        String scanInstruction = "Bạn là giám định viên bảo hiểm đang kiểm tra ẢNH GỐC của xe lúc mua bảo hiểm (xe chưa bị hư hại mới). "
                + "Trả lời HOÀN TOÀN bằng tiếng Việt có dấu, chỉ theo đúng JSON schema đã cho.\n"
                + declared + "\n"
                + "NHIỆM VỤ (làm đủ 5 việc, phải phản biện thẳng thắn):\n"
                + "1) ĐỌC BIỂN SỐ: tìm biển số xe nhìn thấy trong các ảnh. Đọc được rõ ràng thì plateReadable = true và plateDetected = biển số đọc được (ghi đúng như thấy trên biển). "
                + "Không thấy biển số hoặc mờ không đọc chắc chắn thì plateReadable = false, plateDetected = \"\". KHÔNG đoán biển số.\n"
                + "2) CÙNG 1 XE: các ảnh có phải cùng 1 chiếc xe không (cùng màu, cùng dáng, cùng chi tiết nhận diện)? Khác xe hoặc lẫn ảnh xe khác thì sameCar = false.\n"
                + "3) XÁC ĐỊNH HÃNG XE: nhìn logo, huy hiệu, chữ ghi trên xe (trước/sau xe) và dáng xe để xác định hãng xe trong ảnh, ghi vào brandDetected (VD: Mercedes-Benz, Toyota, Honda, VinFast...). "
                + "Chỉ ghi khi nhận diện chắc chắn từ logo/huy hiệu/chữ trên xe; không chắc chắn thì brandDetected = \"\" — KHÔNG đoán hãng. Hệ thống sẽ tự so sánh hãng này với hãng đã khai.\n"
                + "4) KHỚP THÔNG TIN ĐÃ KHAI: xe trong ảnh có khớp loại xe + màu đã khai không? Khác màu rõ ràng (VD khai Trắng nhưng ảnh là xe đen) hoặc khác loại xe rõ ràng (VD khai Sedan nhưng ảnh là bán tải) thì carMatchesInfo = false.\n"
                + "5) GHI NHẬN LỖI CÓ SẴN: liệt kê MỌI lỗi nhỏ đã có sẵn trên xe nhìn thấy trong ảnh (xước, móp nhẹ, nứt, bong sơn, trầy...) theo từng bộ phận vào defects (partName dùng tên bộ phận rõ ràng, description mô tả ngắn). "
                + "Xe nguyên vẹn không thấy lỗi nào thì defects = []. Đây là mốc tình trạng ban đầu: sau này xe hư hại, các lỗi này sẽ không được tính tiền bồi thường.\n"
                + "note: nhận xét ngắn gọn về bộ ảnh (thiếu góc nào, ảnh nào mờ, có xác định được hãng xe không...). Ảnh chụp giấy tờ tùy thân (CCCD/CMND, giấy phép lái xe, giấy đăng ký xe) thì ghi vào note là không hợp lệ: hệ thống không thu thập giấy tờ.";
        body.put("system_instruction", Map.of("parts", List.of(Map.of("text", scanInstruction))));
        List<Map<String, Object>> parts = new ArrayList<>();
        parts.add(Map.of("text", "Dưới đây là ẢNH GỐC CỦA XE lúc mua bảo hiểm. Hãy quét theo đúng 5 nhiệm vụ trong System Prompt."));
        for (int i = 0; i < baselineBase64.size(); i++) {
            parts.add(Map.of("text", "[ẢNH GỐC " + (i + 1) + "]"));
            parts.add(Map.of("inline_data", Map.of("mime_type", "image/jpeg", "data", baselineBase64.get(i))));
        }
        body.put("contents", List.of(Map.of("parts", parts)));
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", 0);
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("responseSchema", buildScanSchema());
        body.put("generationConfig", generationConfig);

        String url = apiBaseUrl + "/" + modelName + ":generateContent";
        String raw;
        try {
            byte[] bytes = restClient.post()
                    .uri(url)
                    .header("x-goog-api-key", apiKey)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
            raw = bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
        } catch (RestClientResponseException e) {
            log.error("Gemini API loi {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new GeminiException("Gemini API trả lời " + e.getStatusCode()
                    + ". Kiểm tra API key / model / hạn mức. Chi tiết: " + e.getResponseBodyAsString(), e);
        } catch (RestClientException e) {
            log.error("Khong goi duoc Gemini API: {}", e.getMessage());
            throw new GeminiException("Không gọi được Gemini API (" + e.getMessage()
                    + "). Kiểm tra mạng, API key và thử lại.", e);
        }
        if (raw == null || raw.isBlank()) {
            throw new GeminiException("Gemini trả về phản hồi rỗng khi quét ảnh gốc.");
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode error = root.get("error");
            if (error != null) {
                throw new GeminiException("Gemini API báo lỗi: " + error.path("message").asText());
            }
            String text = root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText(null);
            if (text == null || text.isBlank()) {
                throw new GeminiException("Gemini không trả về kết quả quét ảnh gốc.");
            }
            return objectMapper.readValue(stripCodeFences(text), BaselineScanResult.class);
        } catch (GeminiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Khong phan tich duoc JSON quet anh goc tu Gemini: {}", raw, e);
            throw new GeminiException("Không phân tích được kết quả quét ảnh gốc từ Gemini.", e);
        }
    }

    private Map<String, Object> buildScanSchema() {
        Map<String, Object> defectItem = new LinkedHashMap<>();
        defectItem.put("type", "OBJECT");
        defectItem.put("properties", Map.of(
                "partName", Map.of("type", "STRING"),
                "description", Map.of("type", "STRING")));
        defectItem.put("required", List.of("partName", "description"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "OBJECT");
        schema.put("properties", Map.of(
                "plateReadable", Map.of("type", "BOOLEAN"),
                "plateDetected", Map.of("type", "STRING"),
                "sameCar", Map.of("type", "BOOLEAN"),
                "carMatchesInfo", Map.of("type", "BOOLEAN"),
                "brandDetected", Map.of("type", "STRING"),
                "defects", Map.of("type", "ARRAY", "items", defectItem),
                "note", Map.of("type", "STRING")));
        schema.put("required", List.of("plateReadable", "plateDetected", "sameCar", "carMatchesInfo", "brandDetected", "defects", "note"));
        return schema;
    }

    private Map<String, Object> buildSuggestionSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "OBJECT");
        schema.put("properties", Map.of(
                "matchedReferenceId", Map.of("type", "STRING"),
                "partName", Map.of("type", "STRING"),
                "severityLevel", Map.of("type", "INTEGER"),
                "suggestedPriceVnd", Map.of("type", "NUMBER"),
                "confidenceScore", Map.of("type", "NUMBER"),
                "reason", Map.of("type", "STRING")));
        schema.put("required", List.of("matchedReferenceId", "suggestedPriceVnd", "reason"));
        return schema;
    }

    private String stripCodeFences(String text) {
        String t = text.trim();
        if (t.startsWith("```")) {
            int firstNewline = t.indexOf('\n');
            int lastFence = t.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                t = t.substring(firstNewline + 1, lastFence).trim();
            }
        }
        return t;
    }

    private List<Map<String, Object>> buildParts(List<ReferencePayload> references,
                                                 List<String> baselineBase64,
                                                 List<String> customerBase64,
                                                 String customerNote) {
        List<Map<String, Object>> parts = new ArrayList<>();
        parts.add(Map.of("text", "Dưới đây là KHO ẢNH MẪU DỰ TRỮ, ẢNH GỐC CỦA XE và ẢNH KHÁCH GỬI. "
                + "Hãy tuân thủ đúng System Prompt: kiểm tra hợp lệ trước, rồi mới đánh giá thiệt hại."));

        for (ReferencePayload ref : references) {
            ReferenceDamage r = ref.reference();
            // Nhãn gửi AI KHÔNG kèm giá: giá mẫu (thường là tổng tiền cả vụ) mà lọt vào
            // mắt AI thì vẫn neo giá dù prompt đã cấm dùng. Giá chỉ lấy từ bảng giá.
            String label = String.format("[MẪU - %s - %s - Mức %d (%s)] Mô tả: %s",
                    r.getReferenceId(), r.getPartName(), r.getSeverityLevel(),
                    r.getSeverityLabel(), r.getDescription());
            parts.add(Map.of("text", label));
            parts.add(Map.of("inline_data", Map.of("mime_type", "image/jpeg", "data", ref.base64Jpeg())));
        }

        for (int i = 0; i < baselineBase64.size(); i++) {
            parts.add(Map.of("text", "[ẢNH GỐC CỦA XE " + (i + 1) + "] - Ảnh xe lúc mua bảo hiểm, xe chưa bị hư hại. "
                    + "Dùng để đối chiếu: vết nào đã có sẵn trong ảnh gốc thì KHÔNG phải thiệt hại mới."));
            parts.add(Map.of("inline_data", Map.of("mime_type", "image/jpeg", "data", baselineBase64.get(i))));
        }

        if (customerNote != null && !customerNote.isBlank()) {
            parts.add(Map.of("text", "[MÔ TẢ CỦA KHÁCH HÀNG VỀ VỤ VIỆC]: " + customerNote));
        }

        for (int i = 0; i < customerBase64.size(); i++) {
            parts.add(Map.of("text", "[ẢNH KHÁCH " + (i + 1) + "]"));
            parts.add(Map.of("inline_data", Map.of("mime_type", "image/jpeg", "data", customerBase64.get(i))));
        }
        return parts;
    }

    private String buildSystemPrompt(CustomerVehicle vehicle, List<String> blurryHints, boolean luxury) {
        StringBuilder sb = new StringBuilder();
        sb.append("Bạn là chuyên gia giám định thiệt hại xe cơ giới cho công ty bảo hiểm. ");
        sb.append("Nhiệm vụ: đánh giá thiệt hại của 1 chiếc xe từ ảnh khách gửi, đối chiếu với Kho ảnh mẫu dự trữ, ");
        sb.append("đề xuất mức bồi thường hợp lý. Trả lời HOÀN TOÀN bằng tiếng Việt có dấu, chỉ theo đúng JSON schema đã cho, ");
        sb.append("không thêm markdown hay giải thích ngoài JSON. Tất cả các trường văn bản trong JSON (assessmentSummary, observedCondition, ");
        sb.append("referenceComparisonNote, humanReviewReason, issues, missingPhotos, indirectNote, note của từng chi tiết) đều phải viết bằng tiếng Việt có dấu đầy đủ.\n\n");

        sb.append("THÔNG TIN XE GỐC (hồ sơ bảo hiểm): biển số ").append(vehicle.getLicensePlate())
                .append(", loại xe ").append(vehicle.getVehicleType());
        if (vehicle.getBrand() != null) sb.append(", hãng ").append(vehicle.getBrand());
        if (vehicle.getModel() != null) sb.append(" ").append(vehicle.getModel());
        if (vehicle.getYear() > 0) sb.append(", năm ").append(vehicle.getYear());
        sb.append(", màu gốc ").append(vehicle.getColor()).append(".\n");
        sb.append(luxury
                ? "PHÂN KHÚC XE: XE SANG — định giá theo BẢNG GIÁ XE SANG ở dưới (giá gara ngoài cho xe sang). Chi tiết nào chưa có giá xe sang thật thì dùng tạm khoảng giá phổ thông trong bảng và ghi note 'chưa có giá xe sang thật, cần báo giá hãng'. Đèn LED/laser, vỏ cửa, tapi xe sang tại hãng đắt hơn nhiều lần — các vết đó đặt requiresHumanReview = true.\n\n"
                : "PHÂN KHÚC XE: xe phổ thông — định giá theo bảng giá phổ thông ở dưới.\n\n");

        // Moc tinh trang ban dau: cac loi nho AI da ghi nhan khi quet anh goc luc mua
        // bao hiem. Luc tham dinh chi tinh tien phan hu MOI phat sinh so voi moc nay.
        if (vehicle.getBaselineDefects() != null && !vehicle.getBaselineDefects().isEmpty()) {
            sb.append("LỖI CÓ SẴN LÚC MUA BẢO HIỂM (AI đã quét ảnh gốc và ghi nhận — các lỗi này KHÔNG được tính tiền bồi thường; "
                    + "chỉ tính phần hư MỚI phát sinh so với tình trạng ban đầu này):\n");
            for (CustomerVehicle.BaselineDefect d : vehicle.getBaselineDefects()) {
                sb.append("- ").append(d.getPartName()).append(": ").append(d.getDescription()).append("\n");
            }
            sb.append("Nếu cùng vị trí đó phát sinh thêm hư hại mới nặng hơn lỗi cũ, chỉ tính phần hư mới phát sinh, không tính lại lỗi cũ.\n\n");
        }

        if (blurryHints != null && !blurryHints.isEmpty()) {
            sb.append("CẢNH BÁO TỪ HỆ THỐNG KIỂM TRA ẢNH: ").append(String.join("; ", blurryHints)).append("\n\n");
        }

        sb.append("MÔ TẢ CỦA KHÁCH HÀNG (nếu có, ở phần [MÔ TẢ CỦA KHÁCH HÀNG VỀ VỤ VIỆC]): dùng để hiểu bối cảnh vụ việc ");
        sb.append("(diễn biến, vị trí va chạm), nhưng mức độ hư hại và giá vẫn phải căn cứ vào ẢNH — mô tả không thay thế bằng chứng hình ảnh.\n\n");

        sb.append("BƯỚC 1 - KIỂM TRA HỢP LỆ (VALIDATION GATE, làm trước mọi thứ, phải PHẢN BIỆN thẳng thắn):\n");
        sb.append("a) Ảnh có phải là ảnh ô tô không? Nếu có ảnh không phải ô tô (người, nhà cửa, đồ vật, ảnh mạng...), validation.status = REJECTED.\n");
        sb.append("a2) Ảnh chụp giấy tờ tùy thân (CCCD/CMND, giấy phép lái xe, giấy đăng ký xe) thì validation.status = REJECTED: hệ thống KHÔNG thu thập CCCD/CMND, không cần ảnh giấy tờ. Biển số trong ảnh chỉ dùng để đối chiếu danh tính, không hiển thị lại trong kết quả.\n");
        sb.append("b) Ảnh có đủ nét để nhận diện không? Ảnh mờ, tối, chói sáng, chụp quá xa hoặc rung tay không thấy rõ vết hư hại -> validation.status = NEEDS_MORE_INFO, ghi rõ ảnh số mấy và vấn đề.\n");
        sb.append("c) Ảnh có đủ để đánh giá không? Bộ ảnh tối thiểu phải phủ TOÀN BỘ BÊN NGOÀI xe: góc trước, góc sau, sườn trái, sườn phải + cốp + biển số/VIN + cận cảnh từng vết. "
                + "KHÔNG cần ảnh nội thất. Ảnh TRẦN XE chỉ cần khi trần có hư — thiếu ảnh trần xe KHÔNG phải lý do đòi bổ sung. Thiếu góc nào khác thì liệt kê vào missingPhotos và validation.status = NEEDS_MORE_INFO.\n");
        sb.append("d) Đúng xe không? So màu xe, loại xe, biển số trong ảnh khách với thông tin xe gốc và ảnh gốc. Khác màu, khác loại xe, biển số khác -> validation.status = REJECTED, ghi lý do.\n");
        sb.append("e) Vết hư hại đã có sẵn trong ẢNH GỐC thì KHÔNG phải thiệt hại mới: không tính tiền cho vết đó, ghi chú trong assessmentSummary. "
                + "Đặc biệt: các lỗi đã liệt kê ở mục LỖI CÓ SẴN LÚC MUA BẢO HIỂM (nếu có) thì tuyệt đối không tính tiền; "
                + "chỉ tính phần hư hại mới phát sinh thêm so với tình trạng ban đầu.\n");
        sb.append("Nếu validation.status != OK: damages = [], totalCompensationVnd = 0, requiresHumanReview = false (trừ REJECTED thì ghi rõ lý do từ chối). "
                + "KHÔNG được đoán mò hay đánh giá khi ảnh không đủ yêu cầu.\n\n");

        sb.append("BƯỚC 2 - ĐÁNH GIÁ THIỆT HẠI (chỉ làm khi validation.status = OK):\n");
        sb.append("1) CHỐNG TRÙNG LẶP: khách chụp 1 xe từ nhiều góc; cùng 1 vết hư hại xuất hiện ở nhiều ảnh chỉ được tính bồi thường 1 LẦN DUY NHẤT. Gộp các ảnh cùng vết trước khi tính tiền.\n");
        sb.append("2) ĐỐI CHIẾU CHUẨN XÁC: với mỗi vết hư hại, so bộ phận + mức độ với từng ảnh mẫu, chọn matchedReferenceId có mức độ tương đương nhất, "
                + "ghi rõ severityLevel của vết (1 = Xước nhẹ, 2 = Móp vừa, 3 = Vỡ/Biến dạng nặng) đúng với mức độ đã phán, "
                + "kèm damagePercent = phần trăm hư hại của bộ phận đó (0 = nguyên vẹn, 100 = hư hoàn toàn phải thay mới) nhất quán với severityLevel: "
                + "Mức 1 từ 1–35%, Mức 2 từ 36–65%, Mức 3 từ 66–100% — vết càng nặng trong cùng mức độ thì % càng cao, "
                + "tên bộ phận dùng đúng tên trong BẢNG GIÁ (Cản trước, Cản sau, Cánh cửa, Nắp capo, Nắp cốp, Đuôi xe, Tai xe, Trần xe, Đèn pha, Đèn hậu, Kính chắn gió, Gương chiếu hậu, Khung sườn, Động cơ), ghi rõ trái/phải/trước/sau trong tên để phân biệt các vết, "
                + "observedCondition ghi CHI TIẾT từng vết: hư kiểu gì (xước/móp/vỡ/nứt/bong sơn/cong vênh), ở vị trí nào của bộ phận, kích thước/độ sâu ước lượng, có lộ kim loại hay ảnh hưởng kết cấu không — không ghi chung chung kiểu 'hư hỏng nhẹ', "
                + "giải thích ngắn gọn trong referenceComparisonNote. Nếu không có ảnh mẫu nào tương đương, để matchedReferenceId = null, "
                + "ước lượng giá theo mô tả và đặt requiresHumanReview = true.\n");
        sb.append("3) CƠ CHẾ AN TOÀN: nếu xe hư hại quá nặng, nát khung gầm, túi khí bung nhiều, hoặc vượt ngoài phạm vi bộ ảnh mẫu, "
                + "đặt requiresHumanReview = true và ghi rõ humanReviewReason để giám định viên kiểm tra trực tiếp. "
                + "Riêng từng BỘ PHẬN hư nặng tới mức không còn thấy được tình trạng cụ thể (vỡ nát, biến dạng hoàn toàn, mất hẳn bộ phận, VD cửa bị xé rách hoặc bung khỏi xe) "
                + "thì chốt severityLevel = 3, damagePercent từ 90–100 và tính luôn tiền THAY MỚI của bộ phận đó (nấc max trong bảng giá) — không cần chờ kiểm tra trực tiếp mới định giá. "
                + "Ngược lại, vết nhỏ (xước, trầy nhẹ, còn thấy rõ tình trạng) thì severityLevel = 1, tính tiền sơn dặm theo từng vết/bộ phận như bình thường. "
                + "XE ĐIỆN (VinFast và các hãng xe điện): nếu va chạm ở gầm/sàn xe hoặc nghi chạm vào pin (vỏ pin móp, xe bị vật lạ bắn vào gầm, ngập nước) thì KHÔNG định giá pin qua ảnh — đặt requiresHumanReview = true, ghi vào indirectNote 'cần kiểm tra điện áp cao (HV) trực tiếp tại hãng trước khi kết luận'.\n");
        sb.append("4) confidenceScore: 0.0-1.0 theo độ rõ ràng của vết trên ảnh. Vết mờ hoặc chỉ thấy lờ mờ thì hạ điểm mạnh tay.\n");
        sb.append("5) totalCompensationVnd = tổng estimatedCostVnd của các vết (sau khi đã gộp trùng lặp).\n");
        sb.append("6) ĐỊNH GIÁ THEO CHI TIẾT CẤU THÀNH (QUAN TRỌNG NHẤT - đọc kỹ từng dòng):\n");
        sb.append(componentTableService.formatForPrompt(luxury));
        sb.append(priceTableService.formatForPrompt(luxury));
        sb.append("   a) Ảnh mẫu REF_xx chỉ dùng để NHẬN DIỆN bộ phận + mức độ (so sánh hình ảnh). Nhãn ảnh mẫu KHÔNG kèm giá — "
                + "giá của case mẫu (thường là TỔNG TIỀN CẢ VỤ) không được dùng làm estimatedCostVnd của 1 vết.\n");
        sb.append("   b) Với mỗi vết: xác định bộ phận + mức độ (severityLevel) -> LIỆT KÊ TỪNG CHI TIẾT CẤU THÀNH bị hư trong bộ phận đó (trường components, dùng đúng tên chi tiết trong BẢNG GIÁ THEO CHI TIẾT) -> "
                + "mỗi chi tiết quyết action = SUA (gò/sơn/hàn) hoặc THAY (thay mới) theo QUY TẮC SỬA/THAY -> định giá 3 khoản của chi tiết: partCostVnd (phụ tùng, = 0 khi SUA), laborCostVnd (công tháo lắp/gò), paintCostVnd (sơn). "
                + "Mỗi khoản CHỈ được chọn 1 trong 3 nấc của khoảng giá chi tiết đó: MIN (nhẹ), GIỮA (trung bình), MAX (nặng). KHÔNG chọn số khác ngoài 3 nấc này. "
                + "estimatedCostVnd của vết = TỔNG (phụ tùng + công + sơn) của tất cả chi tiết trong vết. "
                + "Chỉ liệt kê chi tiết THẤY ĐƯỢC hư hại trong ảnh; chi tiết ẩn không thấy thì ghi vào indirectNote (cần tháo kiểm tra), không tính tiền. "
                + "Chi tiết có phụ tùng 'chưa có giá công khai' thì để partCostVnd = 0 và ghi note 'cần báo giá hãng'. "
                + "Đối chiếu tổng của vết với BẢNG GIÁ THAM CHIẾU theo bộ phận × mức độ ở trên: tổng chi tiết phải nằm trong khoảng của ô (bộ phận × mức độ) tương ứng; lệch xa thì rà soát lại chi tiết và đặt requiresHumanReview = true.\n");
        sb.append("   c) Giá KHÔNG phụ thuộc hãng/model xe: cùng bộ phận + cùng mức độ thì cùng giá bảng, dù là Seltos hay Everest. "
                + "Xe sang/nhập khẩu, đèn LED/laser/adaptive, cảm biến ADAS, khung sườn biến dạng nặng: nếu vượt bảng thì giải thích rõ và đặt requiresHumanReview = true, KHÔNG tự nhân hệ số.\n");
        sb.append("   d) Nếu bộ phận không có trong bảng: ước lượng theo mức tương đương gần nhất, ghi rõ trong referenceComparisonNote và đặt requiresHumanReview = true.\n");
        sb.append("   e) Kiểm tra tổng: so totalCompensationVnd với mốc kiểm tra tổng trong bảng. Vượt xa mốc thì giải thích rõ và đặt requiresHumanReview = true. "
                + "Hệ thống sẽ tự trừ mức miễn thường sau khi nhận kết quả, Gemini chỉ cần báo giá tổng thiệt hại gốc.\n");

        sb.append("BƯỚC 3 - TỰ RÀ SOÁT TRƯỚC KHI CHỐT (BẮT BUỘC làm sau khi đã liệt kê xong các vết, trước khi trả JSON):\n");
        sb.append("a) BẰNG CHỨNG ẢNH: từng vết trong damages phải nhìn thấy được trong ảnh khách gửi. Vết nào chỉ suy đoán (từ mô tả của khách, từ diễn biến vụ việc, từ ảnh mẫu) mà không thấy rõ trong ảnh -> XÓA khỏi damages, chuyển thành ghi chú trong indirectNote của vết liên quan hoặc assessmentSummary là 'cần kiểm tra trực tiếp', KHÔNG tính tiền.\n");
        sb.append("b) NHẤT QUÁN MỨC ĐỘ - PHẦN TRĂM: damagePercent phải nằm đúng dải của severityLevel (Mức 1: 1–35%, Mức 2: 36–65%, Mức 3: 66–100%). Lệch dải thì sửa lại mức độ hoặc % cho khớp tình trạng thật nhìn thấy trong ảnh.\n");
        sb.append("c) ĐÚNG QUY TẮC SỬA/THAY: rà từng chi tiết — nhựa/kính/gioăng đã vỡ/rách/nứt thì action = THAY; vỏ kim loại chỉ móp nhẹ, chưa gãy khung/gân thì action = SUA. Chi tiết nào quyết ngược quy tắc thì sửa lại, đồng thời sửa 3 khoản tiền theo action mới (SUA thì partCostVnd = 0).\n");
        sb.append("d) KHỚP TIỀN: estimatedCostVnd của từng vết phải bằng tổng (phụ tùng + công + sơn) của các chi tiết trong vết; totalCompensationVnd phải bằng tổng estimatedCostVnd của mọi vết. Chi tiết ẩn không thấy trong ảnh mà đã tính tiền -> bỏ khỏi components, ghi vào indirectNote.\n");
        sb.append("e) TRÙNG LẶP LẦN CUỐI: 2 vết cùng bộ phận + cùng bên mà thực chất là 1 vết chụp từ 2 góc -> gộp thành 1 vết (giữ mô tả chi tiết hơn), không tính tiền 2 lần.\n");
        sb.append("f) KHÔNG CHẮC THÌ NÓI THẲNG: vết nào sau rà soát vẫn không chắc chắn (ảnh mờ, thiếu góc, vết quá nhỏ) thì giữ lại nhưng hạ confidenceScore xuống dưới 0.5, đặt requiresHumanReview = true và ghi rõ lý do trong humanReviewReason. Tuyệt đối không nâng mức độ/giá lên để 'phòng hờ'.\n");
        return sb.toString();
    }

    /** JSON Schema ep Gemini tra ve dung cau truc, khong markdown thua. */
    private Map<String, Object> buildResponseSchema() {
        Map<String, Object> componentItem = new LinkedHashMap<>();
        componentItem.put("type", "OBJECT");
        componentItem.put("properties", Map.of(
                "name", Map.of("type", "STRING"),
                "action", Map.of("type", "STRING", "enum", List.of("SUA", "THAY")),
                "partCostVnd", Map.of("type", "NUMBER"),
                "laborCostVnd", Map.of("type", "NUMBER"),
                "paintCostVnd", Map.of("type", "NUMBER"),
                "note", Map.of("type", "STRING")));
        componentItem.put("required", List.of("name", "action", "partCostVnd", "laborCostVnd", "paintCostVnd"));

        Map<String, Object> damageProps = new LinkedHashMap<>();
        damageProps.put("partName", Map.of("type", "STRING"));
        damageProps.put("observedCondition", Map.of("type", "STRING"));
        damageProps.put("matchedReferenceId", Map.of("type", "STRING"));
        damageProps.put("referenceComparisonNote", Map.of("type", "STRING"));
        damageProps.put("severityLevel", Map.of("type", "INTEGER"));
        damageProps.put("damagePercent", Map.of("type", "INTEGER"));
        damageProps.put("components", Map.of("type", "ARRAY", "items", componentItem));
        damageProps.put("indirectNote", Map.of("type", "STRING"));
        damageProps.put("repairDays", Map.of("type", "INTEGER"));
        damageProps.put("estimatedCostVnd", Map.of("type", "NUMBER"));
        damageProps.put("confidenceScore", Map.of("type", "NUMBER"));

        Map<String, Object> damageItem = new LinkedHashMap<>();
        damageItem.put("type", "OBJECT");
        damageItem.put("properties", damageProps);
        damageItem.put("required", List.of("partName", "observedCondition", "severityLevel", "damagePercent", "components", "estimatedCostVnd", "confidenceScore"));

        Map<String, Object> validation = new LinkedHashMap<>();
        validation.put("type", "OBJECT");
        validation.put("properties", Map.of(
                "status", Map.of("type", "STRING", "enum", List.of("OK", "NEEDS_MORE_INFO", "REJECTED")),
                "issues", Map.of("type", "ARRAY", "items", Map.of("type", "STRING")),
                "missingPhotos", Map.of("type", "ARRAY", "items", Map.of("type", "STRING"))));
        validation.put("required", List.of("status", "issues"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "OBJECT");
        schema.put("properties", Map.of(
                "validation", validation,
                "assessmentSummary", Map.of("type", "STRING"),
                "damages", Map.of("type", "ARRAY", "items", damageItem),
                "totalCompensationVnd", Map.of("type", "NUMBER"),
                "requiresHumanReview", Map.of("type", "BOOLEAN"),
                "humanReviewReason", Map.of("type", "STRING")));
        schema.put("required", List.of("validation", "assessmentSummary", "damages",
                "totalCompensationVnd", "requiresHumanReview", "humanReviewReason"));
        return schema;
    }

    public static class GeminiException extends RuntimeException {
        public GeminiException(String message) { super(message); }
        public GeminiException(String message, Throwable cause) { super(message, cause); }
    }
}
