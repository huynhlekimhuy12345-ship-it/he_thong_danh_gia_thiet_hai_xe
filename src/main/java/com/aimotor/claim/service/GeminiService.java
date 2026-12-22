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
    // da so can 5/9, bo phieu muc do + nac gia on dinh hon; chay song song nen
    // thoi gian cho gan nhu khong doi, chi phi API tang ~80% so voi 5 lan).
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
     * chay 9 lan o nhiet do 0 voi cung 1 bo anh + prompt, bo phieu theo tung vet (muc do
     * + nac gia priceTier theo da so / trung vi thap), tien tung vet do BACKEND tinh tu
     * bang gia theo nac da chon (bang gia that theo dung dong xe truoc, bang gia chung
     * fallback), lam tron 500k. Gia van len xuong theo muc do hu hai that, chi khong
     * cho AI ghi so tien nua.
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
                                         List<String> photoViewpoints,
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
                    return assessOnce(vehicle, references, baselineBase64, customerBase64, blurryHints, photoViewpoints, customerNote, luxury);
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
        // Khoa gia theo dung dong xe: tinh key 1 lan roi truyen xuong mergeConsensus.
        String modelKey = priceTableService.modelKeyFor(vehicle);
        return mergeConsensus(runs, luxury, modelKey);
    }

    /**
     * Hop nhat cac lan chay thanh 1 ket qua bang BO PHIEU THEO TUNG VET 2 TANG
     * (khong lay nguyen 1 lan chay o giua nua, cung KHONG loai vet nao):
     * gop vet qua cac lan theo (bo phan chuan + ben); nhom du da so -> muc do
     * + nac gia theo da so; nhom thieu da so -> GIU LAI o nac min + gan co de
     * giam dinh vien xac nhan. Khong co lan OK nao -> lay trang thai nghiem
     * ngat nhat (REJECTED > NEEDS_MORE_INFO) kem cac van de da gom.
     *
     * KHOA GIA (08/12/2026): tien chi do BACKEND tinh tu bang gia theo nac AI
     * chon (bang gia that theo dung dong xe truoc, bang gia chung fallback).
     * Khong doc bat ky so tien nao AI tra ve — cac truong tien trong DTO chi
     * duoc dien o day tu bang gia.
     */
    private GeminiAssessmentResult mergeConsensus(List<GeminiAssessmentResult> runs, boolean luxury, String modelKey) {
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
        List<String> dedupNotes = new ArrayList<>(); // U9: ghi chu gop den bao trung 2 ben
        int confidentCount = 0;
        long total = 0;
        boolean needsVinQuote = false;
        boolean modelFallback = false;
        // U13 (14/12/2026): den pha/den hau bi chia phieu trai/phai giua cac
        // lan chay thi cong bang chung cua ca 2 nhan de xet da so khi tinh
        // tien. Den vo la chac chan, AI chi khong chac ben nao — tien khong
        // duoc tut xuong nac min chi vi nhan bi chia. CLM-20261214-5386: den
        // pha trai 4/9 bi xep thieu so, Ballast tut 5,55tr xuong 2,4tr, tong
        // den 37,806tr thay vi 41,096tr. Nhan trai/phai van gan co giam dinh
        // vien xac nhan o dedupPairedLights (U9).
        Map<String, Integer> lightEvidence = new LinkedHashMap<>();
        for (List<GeminiAssessmentResult.Damage> g : groups.values()) {
            String canon = priceTableService.canonicalPart(g.get(0).getPartName());
            if ("Đèn pha".equals(canon) || "Đèn hậu".equals(canon)) {
                lightEvidence.merge(canon, g.size(), Integer::sum);
            }
        }
        for (Map.Entry<String, List<GeminiAssessmentResult.Damage>> e : groups.entrySet()) {
            List<GeminiAssessmentResult.Damage> g = e.getValue();
            String canonPart = priceTableService.canonicalPart(g.get(0).getPartName());
            boolean confident = g.size() >= need
                    || lightEvidence.getOrDefault(canonPart, 0) >= need;
            if (confident) confidentCount++;
            // Muc do: trung vi thap (VD [7,8] -> 7, [6,7,8] -> 7).
            List<Integer> sevs = new ArrayList<>();
            for (GeminiAssessmentResult.Damage d : g) sevs.add(d.getSeverityLevel());
            sevs.sort(Integer::compareTo);
            int votedSev = sevs.get((sevs.size() - 1) / 2);
            // Kep muc do ve thang 10 muc (phong khi AI tra so le ngoai 1-10).
            votedSev = Math.min(10, Math.max(1, votedSev));
            // Phan tram hu hai: trung vi thap cua nhom (bo qua 0 = AI khong tra),
            // kep vao dai cua muc do da chot de nhat quan (muc n = (n-1)*10+1 den n*10%,
            // VD Muc 7: 61-70%, Muc 10: 91-100%).
            List<Integer> pcts = new ArrayList<>();
            for (GeminiAssessmentResult.Damage d : g) {
                if (d.getDamagePercent() > 0) pcts.add(d.getDamagePercent());
            }
            pcts.sort(Integer::compareTo);
            int rawPct = pcts.isEmpty() ? 0 : pcts.get((pcts.size() - 1) / 2);
            // Hu nang toi muc khong con thay tinh trang bo phan (>= 90%): tinh luon
            // tien THAY MOI — ep Muc 10 (gia lay nac max o duoi). SIET CHAT (03/12):
            // chi tinh destroyed khi vet du da so (confident) VA da so lan thay
            // deu >= 90% — 1 lan thay o 95% khong duoc ep gia len nac max.
            long destroyedVotes = pcts.stream().filter(p -> p >= 90).count();
            boolean destroyed = confident && destroyedVotes >= need;
            if (destroyed) votedSev = 10;
            int votedPct = clampPercentToBand(pcts.isEmpty() ? bandMidPercent(votedSev) : rawPct, votedSev);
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
            long[] modelAnchors = null;
            String modelPart = null;
            if (modelKey != null) {
                modelPart = priceTableService.modelPartKey(rep.getPartName());
                if (modelPart != null) modelAnchors = priceTableService.anchorsForModel(modelKey, modelPart, votedSev);
            } else {
                modelFallback = true;
            }
            // Bo phieu tung CHI TIET trong vet (gop theo ten qua cac lan chay, chot nac
            // tung khoan phu tung/cong/son theo priceTier AI chon). Tien chi tiet do
            // backend tinh tu bang gia — khong doc so tien AI.
            List<String> vinFlags = new ArrayList<>();
            List<GeminiAssessmentResult.Component> mergedComps =
                    mergeComponents(g, rep.getPartName(), confident, luxury, modelKey, votedSev, vinFlags);
            long compSum = 0;
            for (GeminiAssessmentResult.Component c : mergedComps) {
                compSum += c.getPartCostVnd() + c.getLaborCostVnd() + c.getPaintCostVnd();
            }
            if (!vinFlags.isEmpty()) needsVinQuote = true;
            if (confident) {
                if (compSum > 0) {
                    price = compSum;
                    anchorNote = " — Giá do backend tính từ bảng giá theo nấc AI đã chọn (" + g.size() + "/" + ASSESS_RUNS + " lần chạy).";
                } else if (modelAnchors != null) {
                    price = modelAnchors[0];
                    anchorNote = " — Không có chi tiết cấu thành, giá theo nấc min bảng giá theo đúng dòng xe.";
                } else if (anchors != null) {
                    price = anchors[0];
                    anchorNote = " — Không có chi tiết cấu thành, giá theo nấc min bảng giá chung.";
                } else {
                    price = 0;
                    needsVinQuote = true;
                    anchorNote = " — Bộ phận này chưa có giá thật, cần báo giá theo VIN.";
                }
                if (destroyed) {
                    long floor = modelAnchors != null ? modelAnchors[2] : (anchors != null ? anchors[2] : 0);
                    if (floor > 0 && price < floor) price = floor;
                    anchorNote += " Hư nặng không còn thấy tình trạng bộ phận (" + votedPct + "%), tính luôn tiền thay mới (nấc max).";
                }
            } else {
                // SIET CHAT (03/12): vet thieu so (khong du da so) GIU NGUYEN nac min
                // — khong de tong chi tiet ghi de, khong bao gio len nac max.
                uncertain.add(rep.getPartName() + " (chỉ " + g.size() + "/" + ASSESS_RUNS + " lần thấy)");
                if (modelAnchors != null) {
                    price = modelAnchors[0];
                    anchorNote = " — Chỉ xuất hiện ở " + g.size() + "/" + ASSESS_RUNS + " lần chạy, giữ lại ở nấc min (bảng giá theo đúng dòng xe), cần giám định viên xác nhận.";
                } else if (anchors != null) {
                    price = anchors[0];
                    anchorNote = " — Chỉ xuất hiện ở " + g.size() + "/" + ASSESS_RUNS + " lần chạy, giữ lại ở nấc min, cần giám định viên xác nhận.";
                } else {
                    price = 0;
                    needsVinQuote = true;
                    anchorNote = " — Chỉ xuất hiện ở " + g.size() + "/" + ASSESS_RUNS + " lần chạy, chưa có giá thật, cần báo giá theo VIN.";
                }
            }
            // Lam tron gia vet ve boi so 500.000d gan nhat. Tong = tong cac vet nen
            // tong cung tron 500k (finishAssessment tinh lai tong tu cac vet, vi vay
            // chi lam tron o tong se khong co tac dung — lam tron tung vet moi dung).
            price = roundTo500k(price);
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
            // Bang chung AI cho kiem chung chat che (09/12/2026): vet nay duoc
            // bao nhieu trong 9 lan chay thay (1-9), luu kem de doi chieu tong
            // lech lon — truong backend-only, KHONG co trong schema gui Gemini.
            out.setRunsSeen(g.size());
            voted.add(out);
            total += price;
        }
        // U9 (11/12/2026): gop den bao trung 2 ben (xem dedupPairedLights) —
        // AI lap ben trai/phai giua cac lan chay nen 1648/4458 tinh trung den
        // pha (~75tr) trong khi 1558 chi tinh 1 den. Gop xong tinh lai so vet
        // dong thuan (vet bi bo khong con dem).
        total = dedupPairedLights(voted, total, need, uncertain, dedupNotes);
        total = dedupMirroredMinority(voted, total, need, uncertain, dedupNotes);
        confidentCount = 0;
        for (GeminiAssessmentResult.Damage d : voted) if (d.getRunsSeen() >= need) confidentCount++;
        // AI khong con ghi tien nen khong chon "lan chay o giua" theo tong tien nua:
        // lay lan OK dau tien lam khung mang validation/summary, tien lay tu backend.
        GeminiAssessmentResult chosen = okRuns.get(0);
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
        if (!dedupNotes.isEmpty()) {
            chosen.setRequiresHumanReview(true);
            String reason = "AI báo trùng cả 2 bên của cùng 1 loại đèn — đã gộp lại chỉ giữ 1, cần giám định viên xác nhận bên đèn nào thật sự vỡ.";
            chosen.setHumanReviewReason(chosen.getHumanReviewReason() == null || chosen.getHumanReviewReason().isBlank()
                    ? reason : chosen.getHumanReviewReason() + " " + reason);
        }
        if (needsVinQuote) {
            chosen.setRequiresHumanReview(true);
            String reason = "Có vết/chi tiết chưa có giá công khai — cần báo giá theo VIN trước khi chốt tiền.";
            chosen.setHumanReviewReason(chosen.getHumanReviewReason() == null || chosen.getHumanReviewReason().isBlank()
                    ? reason : chosen.getHumanReviewReason() + " " + reason);
        }
        if (modelFallback) {
            chosen.setRequiresHumanReview(true);
            String reason = "Xe chưa có bảng giá theo đúng dòng xe — đang dùng bảng giá chung, cần giám định viên đối chiếu.";
            chosen.setHumanReviewReason(chosen.getHumanReviewReason() == null || chosen.getHumanReviewReason().isBlank()
                    ? reason : chosen.getHumanReviewReason() + " " + reason);
        }
        // Lich su kiem chung: tien do backend tinh tu bang gia theo nac AI chon
        // (AI khong ghi tien), tong chot = tong cac vet, lam tron 500k.
        StringBuilder note = new StringBuilder("Đã chạy kiểm chứng " + ASSESS_RUNS + " lần ở nhiệt độ 0 (" + runs.size() + " lần trả kết quả, trong đó " + n + " lần OK), bỏ phiếu theo từng vết "
                + "(mức độ + % lấy trung vị thấp, đa số " + need + "/" + n + " lần OK; vết chỉ thiểu số lần thấy vẫn giữ lại ở nấc min "
                + "để giám định viên xác nhận; tiền từng vết do backend tính từ bảng giá theo nấc AI đã chọn, làm tròn 500k; "
                + "tổng chốt: ").append(String.format("%,d", total)).append(" đ (").append(confidentCount).append(" vết đồng thuận");
        if (!uncertain.isEmpty()) note.append(", ").append(uncertain.size()).append(" vết chưa chắc chắn giữ ở nấc min");
        if (needsVinQuote) note.append(", có vết cần báo giá theo VIN");
        if (modelFallback) note.append(", xe chưa có bảng giá theo đúng dòng xe");
        note.append(").");
        chosen.setConsensusNote(note.toString());
        return chosen;
    }

    /**
     * U9 (11/12/2026): chong tinh trung den pha / den hau.
     * AI lap ben trai/phai giua cac lan chay (1648/4458 bao ca 2 den pha ~75tr,
     * 1558 chi bao 1 den) — neu ca 2 ben cua cung 1 loai den cung co trong danh
     * sach da chot thi chi giu ben AI thay nhieu lan hon (hoa: muc do cao hon,
     * roi den thu tu xuat hien). Ben bi bo la bao cao trung cua CUNG 1 den that,
     * khong phai vet rieng (khac quy tac U3 giu vet thieu so). Ghi chu vao vet
     * duoc giu de giam dinh vien xac nhan ben nao that su vo.
     * Tra ve tong tien moi (da tru vet bi bo).
     */
    private long dedupPairedLights(List<GeminiAssessmentResult.Damage> voted, long total,
            int need, List<String> uncertain, List<String> notes) {
        String[][] pairs = {{"Đèn pha trái", "Đèn pha phải"}, {"Đèn hậu trái", "Đèn hậu phải"}};
        for (String[] pair : pairs) {
            GeminiAssessmentResult.Damage a = null, b = null;
            for (GeminiAssessmentResult.Damage d : voted) {
                if (pair[0].equals(d.getPartName())) a = d;
                if (pair[1].equals(d.getPartName())) b = d;
            }
            if (a == null || b == null) continue;
            // U9.1 (11/12/2026): ca 2 den deu vo that — neu AI tu tin ve ca 2
            // (du da so) thi GIU CA 2, khong gop. Chi gop khi co it nhat 1 ben
            // thieu da so (kha nang la bao trung 1 den that).
            if (a.getRunsSeen() >= need && b.getRunsSeen() >= need) continue;
            GeminiAssessmentResult.Damage keep, drop;
            if (a.getRunsSeen() != b.getRunsSeen()) {
                keep = a.getRunsSeen() > b.getRunsSeen() ? a : b;
            } else if (a.getSeverityLevel() != b.getSeverityLevel()) {
                keep = a.getSeverityLevel() > b.getSeverityLevel() ? a : b;
            } else {
                keep = a; // hoa: giu vet xuat hien truoc trong danh sach
            }
            drop = keep == a ? b : a;
            voted.remove(drop);
            total -= drop.getEstimatedCostVnd();
            uncertain.removeIf(s -> s.startsWith(drop.getPartName() + " (chỉ "));
            String kind = pair[0].contains("pha") ? "đèn pha" : "đèn hậu";
            String note = "AI báo cả 2 " + kind + ", backend chỉ giữ 1 (" + keep.getPartName()
                    + ", AI thấy " + keep.getRunsSeen() + "/" + ASSESS_RUNS
                    + " lần) — bên đèn còn lại cần giám định viên xác nhận từ ảnh.";
            keep.setReferenceComparisonNote((keep.getReferenceComparisonNote() == null ? "" : keep.getReferenceComparisonNote()) + " " + note);
            notes.add(note);
        }
        return total;
    }


    /**
     * U18 (22/12/2026): vet thieu so 1-2/9 o ben doi dien cua cung 1 bo
     * phan cap (cua, tai xe, guong) trong khi ben kia du da so la bao trung
     * do AI lat guong, khong phai vet rieng. CLM-20261222-2523: cua truoc
     * trai 2/9 (2,3tr) + cua sau trai 2/9 (1,4tr) xuat hien them trong khi
     * cua phai du da so, tong nhay 5,801tr. Chi bo ben thieu so rat yeu
     * (<=2 lan thay) khi ben kia du da so; ca 2 ben du da so thi giu ca 2
     * (hu that ca 2 ben), ca 2 ben thieu so thi giu nguyen o nac min.
     */
    private long dedupMirroredMinority(List<GeminiAssessmentResult.Damage> voted, long total,
            int need, List<String> uncertain, List<String> notes) {
        String[][] pairs = {
            {"Cánh cửa trước trái", "Cánh cửa trước phải"},
            {"Cánh cửa sau trái", "Cánh cửa sau phải"},
            {"Tai xe sau trái", "Tai xe sau phải"},
            {"Gương chiếu hậu trái", "Gương chiếu hậu phải"}};
        for (String[] pair : pairs) {
            GeminiAssessmentResult.Damage a = null, b = null;
            for (GeminiAssessmentResult.Damage d : voted) {
                if (pair[0].equals(d.getPartName())) a = d;
                if (pair[1].equals(d.getPartName())) b = d;
            }
            if (a == null || b == null) continue;
            GeminiAssessmentResult.Damage keep = null, drop = null;
            if (a.getRunsSeen() >= need && b.getRunsSeen() <= 2) { keep = a; drop = b; }
            else if (b.getRunsSeen() >= need && a.getRunsSeen() <= 2) { keep = b; drop = a; }
            // U19 (22/12/2026): cung 1 vet cap bi chia phieu trai/phai
            // (CLM-20261222-4940: cua truoc trai 5/9 + cua truoc phai 4/9,
            // tinh tien ca 2 ben; 4162 chi cua phai 7/9 — chenh 4,726tr).
            // Tong phieu 2 ben <= so lan chay OK (2*need-1) nghia la bang
            // chung chi du cho 1 ben that: chi giu ben thang phieu. Ca 2 ben
            // hu that thi tong phieu vuot han nguong nay va giu ca 2.
            else if (a.getRunsSeen() + b.getRunsSeen() <= 2 * need - 1) {
                if (a.getRunsSeen() != b.getRunsSeen()) {
                    keep = a.getRunsSeen() > b.getRunsSeen() ? a : b;
                } else {
                    keep = a.getSeverityLevel() >= b.getSeverityLevel() ? a : b;
                }
                drop = keep == a ? b : a;
            }
            if (drop == null) continue;
            voted.remove(drop);
            total -= drop.getEstimatedCostVnd();
            uncertain.removeIf(s -> s.startsWith(drop.getPartName() + " (chỉ "));
            String note = "AI báo thêm " + drop.getPartName() + " ở phía yếu phiếu hơn (" + drop.getRunsSeen()
                    + "/" + ASSESS_RUNS + " lần) trong khi " + keep.getPartName()
                    + " đủ đa số — backend coi là báo trùng do lật gương và không tính tiền, giám định viên xác nhận lại từ ảnh.";
            keep.setReferenceComparisonNote((keep.getReferenceComparisonNote() == null ? "" : keep.getReferenceComparisonNote()) + " " + note);
            notes.add(note);
        }
        return total;
    }

    /**
     * Gop cac chi tiet cau thanh cua 1 nhom vet qua cac lan chay: nhom theo ten
     * (da bo dau), action theo da so (THAY thang khi hoa), nac gia theo trung vi
     * thap cua cac lan chay. Tien tung khoan do BACKEND tinh tu bang gia theo nac:
     * phu tung chi tiet dai dien cho ca bo phan thi lay gia that theo dung dong xe
     * (neu co), cac chi tiet con lay khoang gia rieng trong bang chi tiet; cong/son
     * lay trong bang chi tiet. Chi tiet khong co trong bang thi giu lai voi 3 khoan
     * = 0 + note "chưa có giá công khai, cần báo giá hãng". Vet thieu da so -> nac 0.
     * Chi tiet nao trung o thieu gia theo dong xe thi ghi ten vao vinFlags de ben
     * goi gan co bao gia theo VIN.
     */
    private List<GeminiAssessmentResult.Component> mergeComponents(
            List<GeminiAssessmentResult.Damage> group, String partName, boolean confident, boolean luxury,
            String modelKey, int votedSev, List<String> vinFlags) {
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
            List<Integer> tiers = new ArrayList<>();
            for (GeminiAssessmentResult.Component c : cs) {
                if ("THAY".equalsIgnoreCase(c.getAction() == null ? "" : c.getAction().trim())) thayCount++;
                tiers.add(clampTier(c.getPriceTier()));
            }
            String action = thayCount * 2 >= cs.size() ? "THAY" : "SUA";
            tiers.sort(Integer::compareTo);
            int tier = confident ? tiers.get((tiers.size() - 1) / 2) : 0;
            String compName = cs.get(0).getName();
            String note = cs.get(0).getNote();
            // U10 (11/12/2026): vet thieu so (khong du da so) thi linh kien
            // mac dinh SUA, tru khi muc do gan pha huy hoan toan (>= 9).
            // Tranh Tappi cua o CLM-20261211-7432 lat SUA 800k -> THAY 5,51tr
            // chi vi 2/9 lan chay thay (mau qua nho, bo phieu khong vung).
            if (!confident && votedSev < 9 && "THAY".equals(action)) {
                action = "SUA";
                note = appendNote(note, "backend giữ SUA: vết thiểu số, chưa đủ bằng chứng thay mới");
            }
            // U8 (11/12/2026): chan mau thuan go/thay — can truoc C300 Muc 8 o
            // CLM-20261211-4241 bi AI chon SUA cho vo can nhua (tien roi 15,7tr
            // xuong 4,05tr) du mo ta ghi "rach nang, bat buoc thay moi". Vo can
            // nhua o muc nang thi bat buoc THAY, khong duoc SUA.
            // U10 (11/12/2026): nang nguong tu Muc 7 len Muc 8 va chi ap khi
            // vet du da so. Can sau o 1899 bi ep THAY 15,1tr chi vi Muc 7
            // trong khi muc do cua no dao dong 3-5-5-7 (that ra chi mop/xuoc).
            if ("SUA".equals(action) && confident && votedSev >= 8
                    && ComponentTableService.normalize(compName).contains("vo can")) {
                action = "THAY";
                note = appendNote(note, "backend ép THAY: vỏ cản nhựa mức nặng không gò được");
            }
            // U11 (13/12/2026): linh kien con dat tien (khong phai cum chinh
            // theo bang gia dong xe) muon tinh THAY phai co bang chung manh:
            // da so ro ret trong so lan nhac linh kien (>= 2/3) VA hon nua so
            // lan thay vet da bo phieu THAY. Sat sao thi mac dinh SUA + gan co
            // giam dinh vien. Ly do: Tappi cua truoc trai o CLM-20261213-3582
            // lat THAY 9,014tr vs SUA 1,9tr (lech 7,426tr) du cua la vet da so
            // 6/9 — quy tac thieu so cua U10 khong cham toi duoc. Muc >= 9
            // (pha huy gan hoan toan) duoc mien, giong U10.
            boolean inTable = componentTableService.hasComponent(canon, compName, luxury);
            if ("THAY".equals(action) && confident && votedSev < 9 && inTable
                    && priceTableService.modelPartKeyForComponent(canon, partName, compName) == null) {
                long[] thaySnap = componentTableService.snapComponent(canon, compName, "THAY", tier, luxury);
                long thayTotal = thaySnap[0] + thaySnap[1] + thaySnap[2];
                boolean strongVote = thayCount * 3 >= cs.size() * 2 && thayCount * 2 > group.size();
                if (thayTotal > 3_000_000L && !strongVote) {
                    action = "SUA";
                    note = appendNote(note, "backend giữ SUA: phiếu thay " + thayCount + "/" + cs.size()
                            + " chưa đủ mạnh cho linh kiện đắt tiền, cần giám định viên xác nhận");
                }
            }
            // U12 (14/12/2026): cum chinh / vo theo bang gia dong xe (vo can,
            // ton vo, nguyen cum den...) muon tinh THAY o muc trung binh
            // (< 8) phai co phieu manh nhu U11: >= 2/3 lan nhac linh kien VA
            // hon nua so lan thay vet bo phieu THAY. Hoa phieu thi mac dinh
            // SUA + gan co giam dinh vien. Ly do: vo can sau C300 o
            // CLM-20261214-1167 hoa phieu 3/6 o Muc 6, luat hoa -> THAY lam
            // tien nhay 1,7tr len 11,211tr (lech 9,83tr) du ghi chu AI ghi
            // "go nhiet va son lai". Hoa phieu nghia la chua co bang chung vo
            // khong phuc hoi duoc; vo nhua Muc 6 go nhiet duoc. Muc >= 8 duoc
            // mien (vung cua guard U8/U10: vo can muc nang bat buoc THAY).
            if ("THAY".equals(action) && confident && votedSev < 8
                    && priceTableService.modelPartKeyForComponent(canon, partName, compName) != null) {
                // U15 (14/12/2026): noi nguong U12 tu >= 2/3 xuong da so ro
                // (hon nua so lan nhac linh kien VA hon nua so lan thay vet).
                // Nguong 2/3 chan ca da so that: can truoc Muc 7 o
                // CLM-20261214-4997 phieu thay 5/8 bi ep SUA, tien tut
                // 14,238tr xuong 3,507tr. Hoa phieu 3/6 van bi chan nhu cu.
                boolean strongVote = thayCount * 2 > cs.size() && thayCount * 2 > group.size();
                if (!strongVote) {
                    action = "SUA";
                    note = appendNote(note, "backend giữ SUA: phiếu thay " + thayCount + "/" + cs.size()
                            + " chưa đủ mạnh cho cụm chính ở mức trung bình, cần giám định viên xác nhận");
                }
            }
            // U11: ghi phieu thay/sua khi bo phieu khong dong thuan, de file
            // chan doan cho thay quyet dinh nao dang lat qua lat lai.
            if (thayCount > 0 && thayCount < cs.size()) {
                note = appendNote(note, "phiếu thay " + thayCount + "/" + cs.size());
            }
            long[] snapped;
            if (!inTable) {
                // Chi tiet khong co trong bang: giu lai de giam dinh vien thay, tien = 0.
                snapped = new long[]{0, 0, 0};
                note = appendNote(note, "chưa có giá công khai, cần báo giá hãng");
            } else {
                snapped = componentTableService.snapComponent(canon, compName, action, tier, luxury);
                // Phu tung chi tiet dai dien cho ca bo phan: lay gia that theo dung dong xe.
                String compModelPart = priceTableService.modelPartKeyForComponent(canon, partName, compName);
                if ("THAY".equals(action) && compModelPart != null && modelKey != null) {
                    long[] modelAnchors = priceTableService.anchorsForModel(modelKey, compModelPart, votedSev);
                    if (modelAnchors != null) {
                        snapped[0] = modelAnchors[tier];
                    } else {
                        snapped[0] = 0;
                        vinFlags.add(compName);
                        note = appendNote(note, "cần báo giá theo VIN");
                    }
                }
            }
            GeminiAssessmentResult.Component merged = new GeminiAssessmentResult.Component();
            merged.setName(compName);
            merged.setAction(action);
            merged.setPriceTier(tier);
            merged.setPartCostVnd(snapped[0]);
            merged.setLaborCostVnd(snapped[1]);
            merged.setPaintCostVnd(snapped[2]);
            merged.setNote(note);
            out.add(merged);
        }
        // U9 (11/12/2026): chong tinh trung son cua — AI them dong "Son mat
        // ngoai" rieng (~1,8-2,2tr/cua o 1648/4458) trong khi "Ton vo ngoai" /
        // "Vo can nhua" / "Ton capo" da gom tien son. Bo dong son rieng khi
        // cung vet da co chi tiet vo co tien son > 0. Dong son 0d (chua co gia
        // cong khai) duoc giu nguyen de khong mat co bao gia theo VIN.
        boolean shellHasPaint = false;
        for (GeminiAssessmentResult.Component c : out) {
            String n = ComponentTableService.normalize(c.getName());
            if ((n.contains("ton vo") || n.contains("vo can") || n.contains("ton capo"))
                    && c.getPaintCostVnd() > 0) { shellHasPaint = true; break; }
        }
        if (shellHasPaint) {
            out.removeIf(c -> {
                String n = ComponentTableService.normalize(c.getName());
                long cost = c.getPartCostVnd() + c.getLaborCostVnd() + c.getPaintCostVnd();
                return n.contains("son mat ngoai") && cost > 0;
            });
        }
        // U11 (13/12/2026): "cong thao lap cua (sang do)" chi hop ly khi vo
        // thay moi that (sang linh kien sang vo moi). O CLM-20261213-3582 vo
        // cua chi SUA ma van tinh 950k sang do. Khong co chi tiet vo nao THAY
        // thi bo dong nay, giong cach U9 bo dong son trung.
        boolean shellReplaced = false;
        for (GeminiAssessmentResult.Component c : out) {
            String n = ComponentTableService.normalize(c.getName());
            if ((n.contains("ton vo") || n.contains("vo can") || n.contains("ton capo"))
                    && "THAY".equalsIgnoreCase(c.getAction())) { shellReplaced = true; break; }
        }
        if (!shellReplaced) {
            out.removeIf(c -> ComponentTableService.normalize(c.getName()).contains("sang do"));
        }
        // U10 (11/12/2026): den pha vo nat hoan toan (Muc >= 9) phai kem
        // Ballast / driver LED (thay moi). AI luc co luc khong — 3853 co
        // (3,975tr), 3682/7432/1899 mat — gay chenh ~4tr. Backend tu bo sung
        // khi thieu, lay nac cua cum den chinh de gia khop voi lan AI tu bao.
        if (votedSev >= 9 && ComponentTableService.normalize(canon).contains("den pha")) {
            boolean hasBallast = false;
            int clusterTier = 1;
            GeminiAssessmentResult.Component ballastComp = null;
            for (GeminiAssessmentResult.Component c : out) {
                String n = ComponentTableService.normalize(c.getName());
                if (n.contains("ballast") || n.contains("driver")) { hasBallast = true; ballastComp = c; }
                if (n.contains("nguyen cum den pha")) clusterTier = c.getPriceTier();
            }
            // U14 (14/12/2026): Ballast do AI tu bao thi khoa nac theo cum den
            // chinh. Driver LED di kem cum den, cung hang cung doi xe — khong
            // co chuyen cum nac cao ma driver nac thap. O CLM-20261214-8778
            // Ballast bi bo phieu nac rieng thap hon cum, tong den 39,521tr
            // thay vi 41,096tr (lech 1,575tr) cho cung mot cum den vo nat.
            // Khoa nac khong khoa muc do: tien van theo muc hu AI cham, den
            // hu nhe sua thi khong co tien Ballast.
            if (ballastComp != null && "THAY".equalsIgnoreCase(ballastComp.getAction())
                    && ballastComp.getPriceTier() != clusterTier
                    && componentTableService.hasComponent(canon, ballastComp.getName(), luxury)) {
                long[] snapped = componentTableService.snapComponent(canon, ballastComp.getName(), "THAY", clusterTier, luxury);
                ballastComp.setPriceTier(clusterTier);
                ballastComp.setPartCostVnd(snapped[0]);
                ballastComp.setLaborCostVnd(snapped[1]);
                ballastComp.setPaintCostVnd(snapped[2]);
                ballastComp.setNote(appendNote(ballastComp.getNote(),
                        "backend khóa nấc Ballast theo cụm đèn chính (driver đi kèm cụm)"));
            }
            if (!hasBallast && componentTableService.hasComponent(canon, "Ballast / driver LED", luxury)) {
                long[] ballastSnapped = componentTableService.snapComponent(canon, "Ballast / driver LED", "THAY", clusterTier, luxury);
                GeminiAssessmentResult.Component ballast = new GeminiAssessmentResult.Component();
                ballast.setName("Ballast / driver LED");
                ballast.setAction("THAY");
                ballast.setPriceTier(clusterTier);
                ballast.setPartCostVnd(ballastSnapped[0]);
                ballast.setLaborCostVnd(ballastSnapped[1]);
                ballast.setPaintCostVnd(ballastSnapped[2]);
                ballast.setNote("backend bổ sung: đèn vỡ nát hoàn toàn, driver LED đi kèm bắt buộc thay mới");
                out.add(ballast);
            }
        }
        return out;
    }

    /** Kep nac gia AI chon ve 0-2 (phong khi AI tra so le). */
    private static int clampTier(int tier) {
        return Math.max(0, Math.min(2, tier));
    }

    /** Lam tron ve boi so 500.000d gan nhat (tong boi thuong chot theo 500k). */
    private static long roundTo500k(long value) {
        if (value <= 0) return 0;
        return Math.round(value / 500000.0) * 500000;
    }

    /** Noi them ghi chu vao note cu (bo qua khi trung hoac rong). */
    private static String appendNote(String note, String extra) {
        if (extra == null || extra.isBlank()) return note;
        if (note == null || note.isBlank()) return extra;
        if (note.contains(extra)) return note;
        return note + " (" + extra + ")";
    }

    /** Phan tram giua dai cua tung muc do (khi AI khong tra damagePercent):
     *  muc n = (n-1)*10+5 (Muc 1 -> 5%, Muc 5 -> 45%, Muc 10 -> 95%). */
    private static int bandMidPercent(int severityLevel) {
        int sev = Math.min(10, Math.max(1, severityLevel));
        return sev * 10 - 5;
    }

    /** Kep phan tram hu hai vao dai cua muc do (thang 10 muc):
     *  Muc n = (n-1)*10+1 den n*10% (Muc 1: 1-10%, Muc 10: 91-100%). */
    private static int clampPercentToBand(int pct, int severityLevel) {
        int sev = Math.min(10, Math.max(1, severityLevel));
        return Math.max((sev - 1) * 10 + 1, Math.min(sev * 10, pct));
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
                                         List<String> photoViewpoints, String customerNote,
                                         boolean luxury) {
        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Chưa cấu hình Gemini API key. "
                    + "Đặt biến môi trường GEMINI_API_KEY hoặc nhập key ở tab Cài đặt.");
        }
        String model = resolveModel();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("system_instruction", Map.of("parts", List.of(
                Map.of("text", buildSystemPrompt(vehicle, blurryHints, photoViewpoints, luxury)))));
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
                // severityLevel cua goi y gia theo thang TAC GIA cua kho mau (1-3
                // o 20/50/100%) — doi sang thang 10 muc cua ho so (1-2-3 -> 2-5-10,
                // cung % tac gia) truoc khi chot nac, de snapToAnchor van tra dung
                // o gia nhu truoc khi doi thang.
                int liveSev = switch (suggestion.severityLevel()) {
                    case 1 -> 2;
                    case 3 -> 10;
                    default -> 5;
                };
                long snapped = priceTableService.snapToAnchor(
                        suggestion.partName(), liveSev, suggestion.suggestedPriceVnd());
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

    private String buildSystemPrompt(CustomerVehicle vehicle, List<String> blurryHints, List<String> photoViewpoints, boolean luxury) {
        StringBuilder sb = new StringBuilder();
        // Khoa gia theo dung dong xe: tinh 1 lan dung chung cho ca prompt.
        String modelKey = priceTableService.modelKeyFor(vehicle);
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

        // U17 (22/12/2026): nhan goc chup do nguoi dung gan cho tung anh
        // luc tai len — thong tin CHINH THUC, AI khong duoc doan lai ben
        // trai/phai cua anh da co nhan. Den pha lat nhan 5-4 phieu giua cac
        // lan chay (2403 trai 5/9, 5564/9424 phai 5-6/9) vi AI phai tu doan
        // goc chup; co nhan thi ben cua den o anh goc truoc trai la trai.
        if (photoViewpoints != null && photoViewpoints.stream().anyMatch(v -> v != null && !v.isBlank())) {
            sb.append("NHÃN GÓC CHỤP DO NGƯỜI DÙNG GẮN (chính thức, không được đoán lại):\n");
            for (int i = 0; i < photoViewpoints.size(); i++) {
                String v = photoViewpoints.get(i);
                if (v != null && !v.isBlank()) {
                    sb.append("- Ảnh khách ").append(i + 1).append(": ").append(v.trim()).append("\n");
                }
            }
            sb.append("Ảnh đã có nhãn góc trước trái thì đèn pha nhìn thấy trong ảnh đó là ĐÈN PHA TRÁI; góc trước phải là ĐÈN PHA PHẢI; góc sau trái là ĐÈN HẬU TRÁI; góc sau phải là ĐÈN HẬU PHẢI; sườn trái chỉ có bộ phận bên trái, sườn phải chỉ có bộ phận bên phải. Nhãn người dùng gắn thắng mọi suy đoán trái/phải từ nội dung ảnh.\n\n");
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
        sb.append("Nếu validation.status != OK: damages = [], requiresHumanReview = false (trừ REJECTED thì ghi rõ lý do từ chối). "
                + "KHÔNG được đoán mò hay đánh giá khi ảnh không đủ yêu cầu.\n\n");

        // U7 (11/12/2026): AI nham trai/phai o anh chup thang dau/duoi xe
        // (den pha phai 35,4tr luc co luc khong giua 4 lan chay C300) vi anh
        // khong co nhan goc chup. Day AI tu xac dinh goc chup + quy tac guong.
        sb.append("XÁC ĐỊNH GÓC CHỤP VÀ TRÁI/PHẢI (làm TRƯỚC khi liệt kê vết — sai bên là sai tiền):\n");
        sb.append("- Với mỗi ảnh khách, tự xác định góc chụp từ nội dung ảnh: chụp thẳng ĐẦU xe (thấy lưới tản nhiệt + 2 đèn pha), chụp thẳng ĐUÔI xe (thấy cốp + 2 đèn hậu), chụp SƯỜN TRÁI, chụp SƯỜN PHẢI, hoặc CẬN CẢNH 1 vết.\n");
        sb.append("- Ảnh chụp thẳng ĐẦU xe: xe quay mặt về phía người chụp nên bên TRÁI của xe nằm ở bên PHẢI của ảnh, và ngược lại. Ảnh chụp thẳng ĐUÔI xe: người chụp cùng hướng với xe nên bên TRÁI của xe nằm ở bên TRÁI của ảnh. Biển số đọc xuôi (không bị lật ngược) chứng tỏ ảnh không bị lật — cứ theo quy tắc gương này. Mốc phụ để đối chiếu: VÔ-LĂNG ở bên TRÁI của xe (xe Việt Nam lái trái).\n");
        sb.append("- Chỉ báo 1 bộ phận ở 1 bên: đèn pha, đèn hậu, cửa, gương, tai xe đều có trái/phải riêng. Chỉ báo bên nào THẤY RÕ hư trong ảnh. Không báo cả 2 đèn pha (hoặc cả 2 đèn hậu) cùng hư trừ khi CẢ 2 đều vỡ rõ trong ảnh. 1 đèn vỡ thì chỉ báo đúng 1 đèn — đèn còn lại nguyên vẹn thì KHÔNG được báo.\n");
+        // U8 (11/12/2026): den pha phai 35-39tr van con o ca 4 ban sau U7 — AI
+        // ap dung quy tac guong dung nhung van "doi xung hoa" (thay 1 den vo
+        // thi cho rang den con lai cung vo). Cam suy ra tu doi xung + bat so
+        // anh hu voi anh goc cung goc.
+        sb.append("- KHÔNG SUY RA TỪ ĐỐI XỨNG: thấy 1 đèn pha (hoặc đèn hậu) vỡ thì KHÔNG được kết luận đèn còn lại cũng vỡ — đối xứng không phải là bằng chứng hư hại. Mỗi đèn chỉ được báo khi THẤY RÕ chính nó vỡ trong ảnh. So sánh với ảnh gốc cùng góc (ảnh gốc còn nguyên cả 2 đèn): đèn nào trong ảnh hư vẫn giống hệt ảnh gốc thì KHÔNG được báo hư.\n");
        // U9 (11/12/2026): AI lap ben trai/phai cua den giua cac lan chay
        // (1648/4458 bao ca 2 den pha ~75tr, 1558 chi bao den pha phai va bo
        // den pha trai that) — bat buoc suy luan 2 buoc: (1) den vo o ben nao
        // CUA ANH, (2) doi sang ben CUA XE theo quy tac guong; vo-lang + bien
        // so lam neo doi chieu. Ap dung giong nhau cho den pha (mat truoc) va
        // den hau (mat sau).
        sb.append("- XÁC ĐỊNH TRÁI/PHẢI CỦA ĐÈN — BẮT BUỘC LÀM 2 BƯỚC, KHÔNG ĐOÁN BỪA:\n");
        sb.append("  Bước 1: Nhìn ảnh, xác định đèn vỡ ở bên TRÁI hay bên PHẢI CỦA ẢNH (nhìn từ phía người xem ảnh).\n");
        // U16 (22/12/2026): quy tac guong chi dung cho anh DAU xe; anh DUOI
        // xe nguoi chup dung sau xe cung huong voi xe nen trai/phai cua anh
        // TRUNG voi trai/phai cua xe. Ban cu ghi "giong nhau ca dau va duoi"
        // la SAI, khien AI lat nhan den giua cac lan chay (22/12: den pha
        // trai 3/9 -> den pha phai 6/9, tien khong doi 41,096tr).
        sb.append("  Bước 2: Đổi sang bên CỦA XE — QUY TẮC KHÁC NHAU THEO GÓC CHỤP: ảnh ĐẦU xe (xe quay mặt về phía người chụp) thì đèn ở bên TRÁI của ảnh là đèn PHẢI của xe, đèn ở bên PHẢI của ảnh là đèn TRÁI của xe. Ảnh ĐUÔI xe (người chụp đứng sau xe, cùng hướng với xe) thì KHÔNG đổi: đèn ở bên TRÁI của ảnh là đèn hậu TRÁI của xe, đèn ở bên PHẢI của ảnh là đèn hậu PHẢI của xe.\n");
        sb.append("  Ảnh 3/4 GÓC: bên sườn nào NHÌN THẤY được trong ảnh thì đèn ở góc đó thuộc bên đó của xe — thấy sườn trái + đầu xe thì đèn pha nhìn thấy là đèn pha TRÁI; thấy sườn phải + đầu xe thì là đèn pha PHẢI; tương tự cho đèn hậu ở ảnh 3/4 đuôi xe. Không dùng quy tắc gương cho ảnh 3/4.\n");
        sb.append("  Ghi cả 2 bước vào observedCondition, ví dụ: \"đèn vỡ ở bên phải của ảnh → đèn pha trái của xe\". Chỉ báo đúng tên đèn SAU KHI đã đổi xong bước 2.\n");
                sb.append("  Ảnh chụp CHÍNH DIỆN đầu xe: đèn pha nằm ở góc PHẢI của ảnh, cùng phía với VÔ-LĂNG nhìn qua kính chắn gió, là ĐÈN PHA TRÁI của xe. Đèn pha nằm ở góc TRÁI của ảnh, phía ghế phụ, là ĐÈN PHA PHẢI của xe. Nhớ đúng cặp này: phải ảnh + vô-lăng = đèn trái; trái ảnh + ghế phụ = đèn phải.\n");
sb.append("  Đối chiếu bằng vô-lăng (ảnh đầu xe): vô-lăng nhìn qua kính chắn gió nằm ở bên TRÁI của xe — đèn pha nào cùng phía với vô-lăng trong ảnh là đèn pha TRÁI, đèn còn lại là đèn pha PHẢI. Biển số đọc được bình thường (không bị lật) chứng tỏ ảnh không bị lật, quy tắc gương vẫn đúng.\n");
        sb.append("- Mỗi góc chụp chỉ thấy được 1 số bộ phận: ảnh đầu xe chỉ thấy Cản trước, Đèn pha trái/phải, Nắp capo, Kính chắn gió trước; ảnh đuôi xe chỉ thấy Cản sau, Đèn hậu trái/phải, Nắp cốp; ảnh sườn trái chỉ thấy cửa trái, gương trái, tai xe sau trái (và mép cản trước/sau phía trái); ảnh sườn phải tương tự bên phải. Không báo bộ phận ở góc chụp mà ảnh đó không thể thấy được.\n");
        sb.append("- Ghi rõ góc chụp trong observedCondition của từng vết (VD: 'Đèn pha trái vỡ nát — thấy ở ảnh chụp thẳng đầu xe, bên phải của ảnh').\n\n");

        sb.append("BƯỚC 2 - ĐÁNH GIÁ THIỆT HẠI (chỉ làm khi validation.status = OK):\n");
        sb.append("1) CHỐNG TRÙNG LẶP: khách chụp 1 xe từ nhiều góc; cùng 1 vết hư hại xuất hiện ở nhiều ảnh chỉ được tính bồi thường 1 LẦN DUY NHẤT. Gộp các ảnh cùng vết trước khi tính tiền.\n");
        sb.append("2) ĐỐI CHIẾU CHUẨN XÁC: với mỗi vết hư hại, so bộ phận + mức độ với từng ảnh mẫu, chọn matchedReferenceId có mức độ tương đương nhất, "
                + "ghi rõ severityLevel của vết theo thang 10 mức, mỗi mức 10% (Mức 1: 1–10%, Mức 2: 11–20%, Mức 3: 21–30%, Mức 4: 31–40%, Mức 5: 41–50%, Mức 6: 51–60%, Mức 7: 61–70%, Mức 8: 71–80%, Mức 9: 81–90%, Mức 10: 91–100%) đúng với mức độ đã phán, "
                + "kèm damagePercent = phần trăm hư hại của bộ phận đó (0 = nguyên vẹn, 100 = hư hoàn toàn phải thay mới) nhất quán với severityLevel: "
                + "Mức 1 từ 1–10%, Mức 2 từ 11–20%, Mức 3 từ 21–30%, Mức 4 từ 31–40%, Mức 5 từ 41–50%, Mức 6 từ 51–60%, Mức 7 từ 61–70%, Mức 8 từ 71–80%, Mức 9 từ 81–90%, Mức 10 từ 91–100% — vết càng nặng trong cùng mức độ thì % càng cao, "
                + "tên bộ phận (partName) CHỈ được dùng đúng 1 trong các tên sau, không tự đặt tên khác, không ghép 2 tên bằng '/' (VD 'Đuôi xe / Cản sau' là SAI): Cản trước; Cản sau; Đèn pha trái; Đèn pha phải; Đèn hậu trái; Đèn hậu phải; Kính chắn gió trước; Cánh cửa trước trái; Cánh cửa trước phải; Cánh cửa sau trái; Cánh cửa sau phải; Tai xe sau trái; Tai xe sau phải; Nắp cốp; Nắp capo; Gương chiếu hậu trái; Gương chiếu hậu phải; Trần xe; Khung sườn; Động cơ. Mỗi tên trong danh sách chỉ liệt kê TỐI ĐA 1 vết (cùng bộ phận hư 2 chỗ thì gộp thành 1 vết, mô tả cả 2 chỗ trong observedCondition). Cản trước, Cản sau, Nắp cốp, Nắp capo, Kính chắn gió là 1 khối duy nhất, KHÔNG phân trái/phải trong tên — ghi vị trí hư (góc trái/phải) trong observedCondition. Trong referenceComparisonNote KHÔNG ghi số lần chạy (không viết 'x/y lần') — số lần chạy do backend tự ghi. "
                + "observedCondition ghi CHI TIẾT từng vết: hư kiểu gì (xước/móp/vỡ/nứt/bong sơn/cong vênh), ở vị trí nào của bộ phận, kích thước/độ sâu ước lượng, có lộ kim loại hay ảnh hưởng kết cấu không — không ghi chung chung kiểu 'hư hỏng nhẹ', "
                + "giải thích ngắn gọn trong referenceComparisonNote. Nếu không có ảnh mẫu nào tương đương, để matchedReferenceId = null và đặt requiresHumanReview = true.\n");
        sb.append("3) CƠ CHẾ AN TOÀN: nếu xe hư hại quá nặng, nát khung gầm, túi khí bung nhiều, hoặc vượt ngoài phạm vi bộ ảnh mẫu, "
                + "đặt requiresHumanReview = true và ghi rõ humanReviewReason để giám định viên kiểm tra trực tiếp. "
                + "Riêng từng BỘ PHẬN hư nặng tới mức không còn thấy được tình trạng cụ thể (vỡ nát, biến dạng hoàn toàn, mất hẳn bộ phận, VD cửa bị xé rách hoặc bung khỏi xe) "
                + "thì chốt severityLevel = 10, damagePercent từ 90–100 và tính luôn tiền THAY MỚI của bộ phận đó (nấc max trong bảng giá) — không cần chờ kiểm tra trực tiếp mới định giá. "
                + "Ngược lại, vết nhỏ (xước, trầy nhẹ, còn thấy rõ tình trạng) thì severityLevel = 1, tính tiền sơn dặm theo từng vết/bộ phận như bình thường. "
                + "XE ĐIỆN (VinFast và các hãng xe điện): nếu va chạm ở gầm/sàn xe hoặc nghi chạm vào pin (vỏ pin móp, xe bị vật lạ bắn vào gầm, ngập nước) thì KHÔNG định giá pin qua ảnh — đặt requiresHumanReview = true, ghi vào indirectNote 'cần kiểm tra điện áp cao (HV) trực tiếp tại hãng trước khi kết luận'.\n");
        sb.append("4) confidenceScore: 0.0-1.0 theo độ rõ ràng của vết trên ảnh. Vết mờ hoặc chỉ thấy lờ mờ thì hạ điểm mạnh tay.\n");
        sb.append("5) Tổng bồi thường do backend tự tính = tổng tiền các vết (sau khi đã gộp trùng lặp) — AI không ghi trường tổng tiền.\n");
        sb.append("6) ĐỊNH GIÁ THEO CHI TIẾT CẤU THÀNH (QUAN TRỌNG NHẤT - đọc kỹ từng dòng):\n");
        sb.append(componentTableService.formatForPrompt(luxury));
        // U5 (10/12/2026): chi gui bang gia can dung — xe co bang gia theo dung
        // dong xe thi KHONG gui bang gia chung (backend tu fallback khi can),
        // bot thong tin thua lam AI nhieu va ton quota.
        if (modelKey == null) {
            sb.append(priceTableService.formatForPrompt(luxury));
        }
        String modelPriceBlock = priceTableService.formatModelPricesForPrompt(modelKey);
        if (!modelPriceBlock.isBlank()) sb.append(modelPriceBlock);
        sb.append("   a) Ảnh mẫu REF_xx chỉ dùng để NHẬN DIỆN bộ phận + mức độ (so sánh hình ảnh). Nhãn ảnh mẫu KHÔNG kèm giá — "
                + "giá của case mẫu (thường là TỔNG TIỀN CẢ VỤ) không được dùng làm tiền của 1 vết.\n");
        sb.append("   b) Với mỗi vết: xác định bộ phận + mức độ (severityLevel) -> LIỆT KÊ TỪNG CHI TIẾT CẤU THÀNH bị hư trong bộ phận đó (trường components, dùng đúng tên chi tiết trong BẢNG GIÁ THEO CHI TIẾT) -> "
                + "mỗi chi tiết quyết action = SUA (gò/sơn/hàn) hoặc THAY (thay mới) theo QUY TẮC SỬA/THAY + priceTier = 0 (nấc min), 1 (nấc giữa) hoặc 2 (nấc max) trong khoảng giá của chi tiết đó. "
                + "AI KHÔNG ghi số tiền — tiền từng khoản do backend tính từ bảng giá theo nấc đã chọn. Tiền của vết do backend tự tính = tổng các chi tiết, AI không ghi. "
                + "Chỉ liệt kê chi tiết THẤY ĐƯỢC hư hại trong ảnh; chi tiết ẩn không thấy thì ghi vào indirectNote (cần tháo kiểm tra), không tính tiền. "
                + "Chi tiết có phụ tùng 'chưa có giá công khai' thì ghi note 'cần báo giá hãng' (backend để tiền = 0). "
                + "Đối chiếu tổng của vết với bảng giá đã gửi ở trên (theo bộ phận × mức độ): tổng chi tiết phải nằm trong khoảng tương ứng; lệch xa thì rà soát lại chi tiết và đặt requiresHumanReview = true.\n");
        sb.append("   c) GIÁ PHỤ THUỘC ĐÚNG DÒNG XE: mỗi vết tra giá trong BẢNG GIÁ THEO ĐÚNG DÒNG XE ở trên (lấy theo hãng + model + năm của xe trong hồ sơ). "
                + "AI chỉ chọn bộ phận (đúng tên trong bảng) + mức độ (1–10) + nấc giá priceTier (0 = min, 1 = giữa, 2 = max). AI KHÔNG được tự ghi số tiền. "
                + "Xe nào không có trong bảng giá theo dòng xe thì dùng BẢNG GIÁ CHUNG và đặt requiresHumanReview = true, ghi rõ 'xe chưa có bảng giá theo dòng xe'. "
                + "Xe sang/nhập khẩu, đèn LED/laser/adaptive, cảm biến ADAS, khung sườn biến dạng nặng: nếu vượt bảng thì giải thích rõ và đặt requiresHumanReview = true, KHÔNG tự nhân hệ số.\n");
        sb.append("   d) Nếu bộ phận hoặc chi tiết không có trong bảng giá: để giá bằng 0, ghi note 'cần báo giá theo VIN', đặt requiresHumanReview = true. TUYỆT ĐỐI KHÔNG ước lượng, KHÔNG lấy giá bộ phận khác hay xe khác để điền tạm.\n");
        sb.append("   e) Kiểm tra tổng: nếu tổng mức độ hư hại có vẻ vượt xa mốc kiểm tra tổng trong bảng (VD nhiều vết Mức 10) thì giải thích rõ và đặt requiresHumanReview = true. "
                + "Hệ thống tự tính tổng tiền và trừ mức miễn thường sau khi nhận kết quả, Gemini chỉ cần báo mức độ thiệt hại.\n");

        sb.append("BƯỚC 3 - TỰ RÀ SOÁT TRƯỚC KHI CHỐT (BẮT BUỘC làm sau khi đã liệt kê xong các vết, trước khi trả JSON):\n");
        sb.append("a) BẰNG CHỨNG ẢNH: từng vết trong damages phải nhìn thấy được trong ảnh khách gửi. Vết nào chỉ suy đoán (từ mô tả của khách, từ diễn biến vụ việc, từ ảnh mẫu) mà không thấy rõ trong ảnh -> XÓA khỏi damages, chuyển thành ghi chú trong indirectNote của vết liên quan hoặc assessmentSummary là 'cần kiểm tra trực tiếp', KHÔNG tính tiền.\n");
        sb.append("b) NHẤT QUÁN MỨC ĐỘ - PHẦN TRĂM: damagePercent phải nằm đúng dải của severityLevel (Mức 1: 1–10%, Mức 2: 11–20%, Mức 3: 21–30%, Mức 4: 31–40%, Mức 5: 41–50%, Mức 6: 51–60%, Mức 7: 61–70%, Mức 8: 71–80%, Mức 9: 81–90%, Mức 10: 91–100%). Lệch dải thì sửa lại mức độ hoặc % cho khớp tình trạng thật nhìn thấy trong ảnh.\n");
        sb.append("c) ĐÚNG QUY TẮC SỬA/THAY: rà từng chi tiết — nhựa/kính/gioăng đã vỡ/rách/nứt thì action = THAY; vỏ kim loại chỉ móp nhẹ, chưa gãy khung/gân thì action = SUA. Chi tiết nào quyết ngược quy tắc thì sửa lại action và priceTier theo action mới (SUA thì không tính tiền phụ tùng).\n");
        sb.append("d) KHỚP TIỀN: tiền từng vết do backend tính từ các chi tiết, AI chỉ kiểm tra số vết và mức độ, không tự cộng tiền. Chi tiết ẩn không thấy trong ảnh -> bỏ khỏi components, ghi vào indirectNote.\n");
        sb.append("e) TRÙNG LẶP LẦN CUỐI: 2 vết cùng bộ phận + cùng bên mà thực chất là 1 vết chụp từ 2 góc -> gộp thành 1 vết (giữ mô tả chi tiết hơn), không tính tiền 2 lần.\n");
        sb.append("f) KHÔNG CHẮC THÌ NÓI THẲNG: vết nào sau rà soát vẫn không chắc chắn (ảnh mờ, thiếu góc, vết quá nhỏ) thì giữ lại nhưng hạ confidenceScore xuống dưới 0.5, đặt requiresHumanReview = true và ghi rõ lý do trong humanReviewReason. Tuyệt đối không nâng mức độ/giá lên để 'phòng hờ'.\n");
        sb.append("g) KIỂM TRA TRÁI/PHẢI LẦN CUỐI: rà từng vết có trái/phải — vết đó có thật sự ở bên đó không (đối chiếu góc chụp + quy tắc gương + vị trí vô-lăng)? 2 vết cùng loại (VD 2 đèn pha) mà chỉ 1 bên vỡ rõ trong ảnh thì XÓA vết bên kia, chỉ giữ vết bên vỡ thật.\n");
        return sb.toString();
    }

    /** JSON Schema ep Gemini tra ve dung cau truc, khong markdown thua.
     * KHOA GIA (08/12/2026): schema KHONG co bat ky truong tien nao — AI chi
     * chon nac gia priceTier (0=min, 1=giua, 2=max) tung chi tiet, backend tinh
     * tien tu bang gia. priceTier dung INTEGER + mo ta (khong enum) vi Gemini
     * chi ho tro enum on dinh cho STRING; nac le duoc kep ve 0-2 o mergeComponents. */
    private Map<String, Object> buildResponseSchema() {
        Map<String, Object> componentItem = new LinkedHashMap<>();
        componentItem.put("type", "OBJECT");
        componentItem.put("properties", Map.of(
                "name", Map.of("type", "STRING"),
                "action", Map.of("type", "STRING", "enum", List.of("SUA", "THAY")),
                "priceTier", Map.of("type", "INTEGER", "description", "Nac gia trong khoang gia cua chi tiet: 0 = min, 1 = giua, 2 = max"),
                "note", Map.of("type", "STRING")));
        componentItem.put("required", List.of("name", "action", "priceTier"));

        Map<String, Object> damageProps = new LinkedHashMap<>();
        // U1 (10/12/2026): partName CHI duoc chon trong danh sach ten chuan —
        // AI tu dat ten ("Duoi xe / Can sau", "Can truoc ben trai"...) lam bang
        // thay doi khop sai vet va tinh trung tien. Loa cua la chi tiet trong
        // cua, khong phai vet rieng nen khong co trong danh sach.
        damageProps.put("partName", Map.of("type", "STRING", "enum", List.of(
                "Cản trước", "Cản sau",
                "Đèn pha trái", "Đèn pha phải",
                "Đèn hậu trái", "Đèn hậu phải",
                "Kính chắn gió trước",
                "Cánh cửa trước trái", "Cánh cửa trước phải",
                "Cánh cửa sau trái", "Cánh cửa sau phải",
                "Tai xe sau trái", "Tai xe sau phải",
                "Nắp cốp", "Nắp capo",
                "Gương chiếu hậu trái", "Gương chiếu hậu phải",
                "Trần xe", "Khung sườn", "Động cơ")));
        damageProps.put("observedCondition", Map.of("type", "STRING"));
        damageProps.put("matchedReferenceId", Map.of("type", "STRING"));
        damageProps.put("referenceComparisonNote", Map.of("type", "STRING"));
        damageProps.put("severityLevel", Map.of("type", "INTEGER"));
        damageProps.put("damagePercent", Map.of("type", "INTEGER"));
        damageProps.put("components", Map.of("type", "ARRAY", "items", componentItem));
        damageProps.put("indirectNote", Map.of("type", "STRING"));
        damageProps.put("repairDays", Map.of("type", "INTEGER"));
        damageProps.put("confidenceScore", Map.of("type", "NUMBER"));

        Map<String, Object> damageItem = new LinkedHashMap<>();
        damageItem.put("type", "OBJECT");
        damageItem.put("properties", damageProps);
        damageItem.put("required", List.of("partName", "observedCondition", "severityLevel", "damagePercent", "components", "confidenceScore"));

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
                "requiresHumanReview", Map.of("type", "BOOLEAN"),
                "humanReviewReason", Map.of("type", "STRING")));
        schema.put("required", List.of("validation", "assessmentSummary", "damages",
                "requiresHumanReview", "humanReviewReason"));
        return schema;
    }

    public static class GeminiException extends RuntimeException {
        public GeminiException(String message) { super(message); }
        public GeminiException(String message, Throwable cause) { super(message, cause); }
    }
}
