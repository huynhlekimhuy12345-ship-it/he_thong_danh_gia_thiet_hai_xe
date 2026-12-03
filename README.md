# AI Motor Claim Assessor

Hệ thống thẩm định thiệt hại xe cơ giới tự động bằng AI — tải nhiều ảnh xe bị hư hại,
đối chiếu với **Kho ảnh mẫu dự trữ** bằng Google Gemini 3.8 Flash, đề xuất mức bồi thường hợp lý.

## Luồng nghiệp vụ

```
1. Mua bảo hiểm — đăng ký hồ sơ xe gốc (tab Mua bảo hiểm)
   Ghi đầy đủ: tên chủ xe + ngày sinh chủ xe + biển số + SĐT + loại xe + hãng/dòng/năm + màu xe
   + chụp ảnh toàn bộ xe lúc còn nguyên vẹn (toàn bộ bên ngoài: 4 góc + trần xe + biển số/VIN + cốp)
   → AI QUÉT ảnh gốc trước khi nhận hồ sơ: biển số trong ảnh phải khớp biển số
     đã nhập, các ảnh phải cùng 1 xe và khớp thông tin đã khai — sai thì TỪ CHỐI
     đăng ký; hãng xe cũng được kiểm tra chặt: AI đọc hãng từ logo/huy hiệu trong
     ảnh, backend tự so với hãng đã khai (VD: ảnh Mercedes mà khai Toyota là bị
     từ chối); AI đồng thời ghi lại các lỗi nhỏ có sẵn trên xe (mốc tình trạng
     ban đầu) — lúc thẩm định các lỗi này KHÔNG tính tiền, chỉ tính hư mới phát sinh
   → Lưu xong form tự xóa sạch để đăng ký xe khác ngay
   → Khai sai thông tin thì ở danh sách "Xe đã đăng ký" có nút "✏️ Sửa" (sửa
     tên chủ xe, ngày sinh, SĐT, loại xe, hãng/dòng/năm, màu — biển số là khóa
     định danh nên không sửa; muốn đổi biển số/ảnh gốc thì xóa và đăng ký lại)
     và nút "🗑️ Xóa" (xóa hồ sơ + ảnh gốc của xe, lịch sử thẩm định vẫn giữ)
        ↓
2. Xe bị thiệt hại → nhập biển số + SĐT + loại xe đã đăng ký (tab Thẩm định)
   → hệ thống hiện xe gốc (thông tin + ảnh gốc) để người dùng XÁC NHẬN đúng xe
   → chỉ sau khi xác nhận mới được chụp ảnh hư hại gửi AI đánh giá
   → có thể ghi thêm mô tả về vụ việc (không bắt buộc) — AI dùng để hiểu bối cảnh,
     mức giá vẫn căn cứ vào ảnh; mô tả được lưu cùng hồ sơ và hiện ở kết quả
        ↓
3. Backend xác minh danh tính xe: đúng biển số + đúng SĐT + đúng loại xe
   → SAI 1 trong 3 = từ chối hồ sơ ngay, không gọi AI (tiết kiệm token, chống gian lận)
        ↓
4. Kiểm tra ảnh đầu vào: đủ số lượng, đúng định dạng, đo độ nét (Laplacian)
        ↓
5. Thẩm định chạy NỀN: gửi hồ sơ xong hệ thống trả ngay hồ sơ ở trạng thái
   "Đang xử lý" (PROCESSING), Gemini chạy ở luồng nền — người dùng bấm
   "Thoát ra" ở màn hình chờ để kiểm tra hồ sơ khác / làm việc khác thoải mái,
   AI xong thì CHUÔNG 🔔 ở góc trên báo (số đỏ + danh sách hồ sơ mới xong,
   bấm vào là mở chi tiết hồ sơ đó). Gọi Gemini 5 lần song song (cùng 1 bộ ảnh
   + prompt, nhiệt độ 0) gồm:
   [ảnh mẫu + nhãn] + [ảnh gốc của xe] + [ảnh khách] + system prompt
   - Bỏ phiếu theo từng vết 2 tầng: vết đủ 3/5 lần thì mức độ lấy trung vị và
     GIÁ VẾT LẤY TRUNG VỊ của các lần chạy rồi chốt về nấc giá gần nhất
     (min/giữa/max) — giảm chênh lệch tổng tiền giữa các lần thẩm định; vết chỉ
     thiểu số lần thấy vẫn GIỮ LẠI (không loại) nhưng chỉ lấy nấc min + gắn cờ
     để giám định viên xác nhận — không vết nào bị mất khỏi tổng. Giá vẫn lên
     xuống theo mức độ hư hại thật, chỉ không chọn số lẻ giữa các nấc nữa; số
     lần OK không đủ đa số thì chuyển giám định viên
   - Cổng kiểm tra (validation gate): AI PHẢN BIỆN nếu ảnh mờ, không phải xe,
     thiếu góc, sai xe → trả NEEDS_MORE_INFO / REJECTED + liệt kê cần bổ sung
   - Chống trùng lặp: 1 vết ở nhiều góc chỉ tính tiền 1 lần
   - Mỗi vết kèm % HƯ HẠI của bộ phận (VD cửa hư hại ~55%) nhất quán với mức
     độ: Mức 1 = 1–35%, Mức 2 = 36–65%, Mức 3 = 66–100% — kết quả hiện cột
     "Mức độ hư hại" kèm thanh %; % bỏ phiếu trung vị 9 lần chạy và được kẹp
     vào dải của mức độ đã chốt (giá vẫn theo mức độ × bảng giá như cũ)
   - Vết hư ≥ 90% (không còn thấy tình trạng bộ phận) → ép Mức 3 + tính luôn
     tiền thay mới nấc max; vết nhỏ còn thấy rõ → Mức 1 sơn dặm từng chi tiết
   - Mỗi vết ghi chi tiết: hư kiểu gì, ở đâu, mức độ + %, CÁCH SỬA đề xuất
     (sơn dặm / gò + sơn / thay mới + sơn theo bảng giá) và KHOẢNG chi phí dao
     động (min–max) bên dưới giá ước tính — hiện ở kết quả và form in
   - Khấu hao theo đời xe (bảng Bảo Việt): phụ tùng thay mới (vết Mức 3) bị trừ
     theo tuổi xe — dưới 3 năm 0%, 3–<6 năm 15%, 6–<15 năm 25%, từ 15 năm 50%
     (kính chắn gió/gương không trừ; sơn dặm/gò sơn không trừ) — xe 2025 thay
     cửa được đủ tiền, xe 2013 chỉ còn 75%
   - Đối chiếu từng vết với ảnh mẫu gần nhất → matchedReferenceId
   - Quá nặng / ngoài phạm vi mẫu → requiresHumanReview = true
        ↓
6. Kết quả JSON → lưu SQLite → hiển thị + giám định viên chốt cuối
   (cùng 1 xe mà tổng lệch quá 1tr so với lần thẩm định trước thì gắn cờ kiểm tra tay)
   - Dưới nhận xét của AI luôn có dòng: "Mọi thông tin đều mang tính chất tham
     khảo, không có tính xác thực cao."
   - Giám định viên bấm "✏️ Chỉnh sửa báo cáo" để sửa từng vết (bộ phận, tình
     trạng, mức độ, giá, thêm/xóa vết — tổng tự tính lại), lưu vào hồ sơ (đánh
     dấu "đã chỉnh sửa thủ công") rồi mới bấm "🖨️ In form đánh giá" để in form
     (thông tin xe + bảng vết + tổng tiền + chỗ ký tên; in giấy hoặc lưu PDF)
   - Mọi lần AI chạy (quét ảnh gốc / thẩm định / gợi ý giá) đều hiện màn hình
     chờ "AI cần vài phút để xử lý thông tin, mong quý khách quay lại sau."
     Riêng thẩm định có thêm nút "Thoát ra — AI chạy nền, xong sẽ báo chuông"
   - Ở màn hình chỉnh sửa báo cáo, đổi % hư hại thì mức độ tự chuyển theo dải
     (≤35% = Mức 1, 36–65% = Mức 2, ≥66% = Mức 3) và ngược lại; form in cũng
     ghi kèm % hư hại từng vết
   - Mỗi lần AI quét ảnh (đăng ký / thẩm định / sửa tay) đều ghi 1 mốc vào
     LỊCH SỬ TÌNH TRẠNG XE (xem ở tab Mua bảo hiểm → nút "📋 Lịch sử tình trạng"
     cạnh từng xe)
        ↓
7. Tra cứu tình trạng bồi thường (tab Tra cứu bồi thường)
   Nhập biển số + loại xe + SĐT → chỉ xe mình mới xem được hồ sơ của mình
        ↓
8. Tìm gara sửa xe (tab Gara sửa xe): hệ thống tự định vị vị trí của bạn
   (trình duyệt hỏi quyền; vị trí chỉ dùng trong trình duyệt) rồi hiện bản đồ
   Google Maps căn giữa theo vị trí + danh sách gara gần nhất kèm khoảng cách
   và nút chỉ đường; chưa định vị được thì mặc định khu vực Đà Nẵng — nút chọn
   nhanh: gara ô tô / sơn xe / gò hàn / thay kính / lốp xe / đồng sơn; bấm vào
   gara trên bản đồ để xem địa chỉ, SĐT, đánh giá (không cần API key; bản đồ
   chỉ hiện khi mở app qua http://localhost:8080, nút "Mở trong Google Maps"
   dùng được mọi lúc)

9. Lưu hồ sơ vào kho mẫu (tùy chọn, sau khi thẩm định xong)
   Bấm "💾 Lưu vào kho mẫu" ở kết quả thẩm định hoặc ở lịch sử → mỗi vết hư
   hại thành 1 ảnh mẫu (ảnh khách gửi + bộ phận + mức độ + giá ước tính +
   thông tin xe) để AI đối chiếu các vụ tương tự sau này, kể cả khác loại xe
```

### Bảo mật thông tin cá nhân

- **Hệ thống KHÔNG thu thập CCCD/CMND.** Ảnh chụp giấy tờ tùy thân (CCCD/CMND,
  giấy phép lái xe, giấy đăng ký xe) bị AI từ chối ngay (validation gate).
- **Biển số + SĐT luôn hiển thị dạng che** ở mọi màn hình: biển số giữ 3 ký tự
  đầu + 2 ký tự cuối (VD: `51H***45`), SĐT giữ 3 số đầu + 2 số cuối
  (VD: `090*****67`). Biển số đầy đủ chỉ dùng nội bộ để đối chiếu danh tính.
- **Ảnh mẫu trong kho đã kiểm tra: không có biển số đọc được** (biển số ngoài
  khung hình hoặc đã được nguồn gốc làm mờ/trắng).
- **Nhật ký xác minh danh tính lưu riêng vào SQLite** (`storage/verification-audit.db`,
  bảng `verification_log`): mỗi lần xác minh (gửi thẩm định / tra cứu / xác nhận
  xe gốc) ghi lại biển số + SĐT + loại xe đã nhập, từng mục khớp hay không, lý do
  và mã hồ sơ. File này CHỈ ở máy chạy app, không đưa lên database vận hành,
  không trả về qua API, không commit lên git. Xem lại bằng DB Browser for SQLite:
  `SELECT * FROM verification_log ORDER BY created_at DESC LIMIT 50;`

## Yêu cầu

| Thứ | Phiên bản / ghi chú |
|---|---|
| JDK | 17+ |
| Maven | 3.9+ |
| SQLite | 1 file duy nhất (`storage/aimotor.db`), app tự tạo bảng khi chạy — không cần cài thêm database |
| Gemini API key | Lấy tại https://aistudio.google.com/apikey (miễn phí có hạn mức) |

## Chạy trên máy Windows (Antigravity)

Mở terminal tại thư mục dự án rồi chạy từng lệnh (copy nguyên khối):

```powershell
# 1. Vào thư mục dự án (đổi đường dẫn theo máy của bạn)
cd "C:\Users\Huynh Huy\Downloads\he_thong_danh_gia_thiet_hai_xe"

# 2. Cấu hình Gemini API key (CHỈ 1 lần, key không commit lên git)
$env:GEMINI_API_KEY="AIza...key-cua-ban..."

# 3. Build + chạy (lần đầu tải dependency hơi lâu)
mvn spring-boot:run
```

Mở trình duyệt: **http://localhost:8080**

- Lần chạy đầu, hệ thống tự seed **105 ảnh mẫu** vào Kho ảnh mẫu (4 ảnh test
  REF_01–REF_04 + 42 ảnh case MoMo REF_05–REF_18 + REF_19 Mercedes).
- API key cũng có thể nhập ở tab **Cài đặt** trên giao diện (lưu vào SQLite, ưu tiên hơn biến môi trường).

## Cấu trúc dự án

```
ai-motor-claim-assessor/
├── pom.xml                                  Spring Boot 3.3.5, Java 17, SQLite, Thumbnailator
├── src/main/java/com/aimotor/claim/
│   ├── AiMotorClaimAssessorApplication.java
│   ├── model/          ReferenceDamage, CustomerVehicle, ClaimAssessment, AppConfig
│   ├── repository/     JDBC (SQLite) cho 4 bảng: customer_vehicles, claim_assessments, reference_damages, app_config
│   ├── service/
│   │   ├── DatabaseService.java          Mo file SQLite + tao bang (storage/aimotor.db)
│   │   ├── GeminiService.java            Gọi Gemini 3.8 Flash, system prompt + responseSchema
│   │   ├── ClaimAssessmentService.java   Điều phối: xác minh xe → kiểm tra ảnh → gọi AI → lưu
│   │   ├── VehicleService.java           Đăng ký xe + chuẩn hóa biển số/SĐT
│   │   ├── ReferenceLibraryService.java  Kho ảnh mẫu
│   │   ├── ImagePreprocessingService.java Resize 1024px + JPG 85% + Base64 (Thumbnailator)
│   │   ├── ImageSharpnessService.java   Đo độ mờ bằng phương sai Laplacian
│   │   └── AppConfigService.java        API key lưu SQLite
│   ├── controller/     Reference / Vehicle / Assessment / Config + GlobalExceptionHandler
│   ├── dto/            GeminiAssessmentResult (JSON Gemini trả về)
│   └── seed/DataSeeder.java   Seed 4 ảnh mẫu + tạo thư mục storage
├── src/main/resources/
│   ├── application.properties
│   └── static/index.html        Giao diện Dark Tech (nền tối, xanh ngọc #10B981, glassmorphism)
└── storage/reference-damages/   4 ảnh mẫu seed (AI tạo để test ngay)
    ├── ref-01-bumper-scratch.jpg   REF_01 · Cản trước · Mức 1 · 1.500.000 ₫
    ├── ref-02-door-dent.jpg        REF_02 · Cửa sau bên phụ · Mức 2 · 4.500.000 ₫
    ├── ref-03-headlight-broken.jpg REF_03 · Đèn pha trái · Mức 3 · 3.800.000 ₫
    └── ref-04-hood-crushed.jpg     REF_04 · Nắp capo · Mức 3 · 12.000.000 ₫
```

> ⚠️ 4 ảnh mẫu là ảnh AI tạo ra để **test luồng ngay** — khi chạy thật, hãy thay bằng ảnh
> thiệt hại thật (kèm giá sửa chữa thực tế) qua tab **Kho ảnh mẫu**.

## Thêm ảnh mẫu: từ hồ sơ thẩm định, hoặc thả file vào folder

Ảnh mẫu mới chủ yếu đến từ **hồ sơ thẩm định của khách**: sau khi AI thẩm định
+ định giá xong 1 hồ sơ, bấm **💾 Lưu vào kho mẫu** ở kết quả thẩm định hoặc ở
lịch sử — mỗi vết hư hại thành 1 ảnh mẫu (ảnh khách gửi + bộ phận + mức độ +
giá ước tính + thông tin xe: loại xe, hãng, dòng, năm, màu), để AI đối chiếu
cho các vụ tương tự sau này, kể cả khác loại xe. Ảnh trùng nội dung (cùng ảnh,
khác tên file) sẽ bị chặn nhờ mã SHA-256.

Ngoài ra có thể copy trực tiếp file ảnh (JPG/PNG/WebP) vào
thư mục `storage/reference-damages/` rồi bấm nút **🔄 Quét folder ảnh mẫu** ở tab
**Kho ảnh mẫu** (app cũng tự quét mỗi lần khởi động). Ảnh mới được nhận vào kho ở
dạng **nháp** với mã `REF_xx` tự tăng, gắn cờ `needsMetadata = true` — ảnh nháp
**tạm thời không được gửi cho AI** (tránh định giá 0 đồng). Bấm **✏️ Sửa** trên thẻ
ảnh để bổ sung bộ phận + mức độ + giá chuẩn, lưu xong ảnh mới được đưa vào thẩm định.

**Nhập đủ giá ngay bằng file metadata kèm theo:** đặt cạnh file ảnh một file
JSON cùng tên (VD: `ref-05-seltos-thuy-kich.jpg` + `ref-05-seltos-thuy-kich.json`)
với nội dung:

```json
{
  "partName": "Động cơ (thủy kích)",
  "severityLevel": 3,
  "severityLabel": "Mức 3: Vỡ/Biến dạng nặng",
  "description": "Xe bị ngập nước, hư hỏng động cơ.",
  "standardPriceVnd": 42000000
}
```

Lúc quét, ảnh có file metadata hợp lệ (đủ `partName` + `standardPriceVnd > 0`)
sẽ vào thẳng kho chính thức, không cần bổ sung tay. 14 case MoMo (REF_05–REF_18,
42 ảnh) đã kèm sẵn file `.json` theo cách này.

## API chính

| Method | Endpoint | Mô tả |
|---|---|---|
| GET | `/api/references` | Liệt kê kho ảnh mẫu |
| POST | `/api/references/scan` | Quét folder `storage/reference-damages/` — ảnh mới vào kho dạng nháp |
| PUT | `/api/references/{id}` | Bổ sung / sửa metadata ảnh mẫu (bộ phận, mức độ, giá chuẩn) |
| POST | `/api/references/{id}/suggest-price` | Gemini gợi ý giá chuẩn cho ảnh mẫu mới theo ảnh mẫu cũ |
| GET | `/api/references/{id}/image` | Xem ảnh mẫu |
| DELETE | `/api/references/{id}` | Xóa ảnh mẫu |
| POST | `/api/vehicles` | Đăng ký hồ sơ xe + ảnh gốc (multipart) — AI quét ảnh gốc trước khi nhận: biển số trong ảnh phải khớp, cùng 1 xe, khớp thông tin đã khai; ghi lại lỗi có sẵn |
| GET | `/api/vehicles` | Liệt kê xe đã đăng ký |
| GET | `/api/vehicles/{plate}` | Tra xe theo biển số |
| GET | `/api/vehicles/by-id/{id}/condition-history` | Lịch sử tình trạng xe (mốc đăng ký / thẩm định / sửa tay) |
| GET | `/api/vehicles/by-id/{id}` | Hồ sơ xe đầy đủ theo id (chỉ cho form chỉnh sửa hồ sơ) |
| PUT | `/api/vehicles/{id}` | Chỉnh sửa thông tin hồ sơ xe (tên chủ xe, ngày sinh, SĐT, loại xe, hãng/dòng/năm, màu — biển số không sửa) |
| DELETE | `/api/vehicles/{id}` | Xóa hồ sơ xe + ảnh gốc của xe (lịch sử thẩm định vẫn giữ) |
| POST | `/api/assessments` | Gửi hồ sơ thẩm định (multipart: `licensePlate`, `customerPhone`, `vehicleType`, `photos[]`, `customerNote` không bắt buộc) |
| PUT | `/api/assessments/{id}/damages` | Giám định viên chỉnh sửa các vết/gia sau khi AI ra báo cáo (tính lại tổng, đánh dấu sửa tay) |
| GET | `/api/prices/suggest?partName=&severityLevel=` | Gợi ý giá theo bảng giá (3 nấc min/giữa/max) cho màn hình chỉnh sửa báo cáo — đổi mức độ/bộ phận là giá tự gợi ý nấc giữa, vẫn sửa tay được |
| POST | `/api/assessments/{id}/save-to-library` | Lưu hồ sơ đã thẩm định vào kho mẫu (mỗi vết → 1 ảnh mẫu) |
| GET | `/api/assessments` | Lịch sử thẩm định |
| GET | `/api/assessments/plate/{plate}` | Lịch sử theo biển số |
| GET / POST | `/api/config`, `/api/config/gemini-key` | Xem / lưu Gemini API key |
| GET / POST | `/api/config/deductible` | Xem / lưu mức miễn thường (VND/vụ) |

## JSON kết quả thẩm định (AI trả về)

```json
{
  "validation": {
    "status": "OK",
    "issues": [],
    "missingPhotos": []
  },
  "assessmentSummary": "Tóm tắt tổng quan tình trạng thiệt hại của chiếc xe",
  "damages": [
    {
      "partName": "Cản trước",
      "observedCondition": "Xước dài nhẹ trên sơn cản trước",
      "matchedReferenceId": "REF_01",
      "referenceComparisonNote": "Mức độ tương đương REF_01: cùng xước sơn, không móp",
      "estimatedCostVnd": 1500000,
      "confidenceScore": 0.92
    }
  ],
  "totalCompensationVnd": 1500000,
  "deductibleVnd": 500000,
  "netCompensationVnd": 1000000,
  "requiresHumanReview": false,
  "humanReviewReason": ""
}
```

`totalCompensationVnd` là tổng thiệt hại ước tính; hệ thống tự trừ mức miễn
thường (`deductibleVnd`, mặc định 500.000đ/vụ) để ra `netCompensationVnd` —
số bồi thường thực nhận đề xuất. Xem mục Mức giá tham chiếu (MoMo) bên dưới.

`validation.status` có 3 giá trị: `OK` (đủ điều kiện), `NEEDS_MORE_INFO`
(thiếu/mờ/sai ảnh — kèm danh sách cần bổ sung), `REJECTED` (không phải xe / sai xe).

## Lưu ý quan trọng

- **Kết quả AI chỉ là mức đề xuất.** Giám định viên chốt cuối cùng, nhất là khi
  `requiresHumanReview = true` hoặc độ tin cậy thấp.
- **Bảo mật:** API key không bao giờ commit lên git. Ảnh khách hàng được gửi lên
  Google Gemini API để phân tích — cần có sự đồng ý của khách hàng trong quy trình thật.
- **Bộ ảnh tối thiểu** để AI đánh giá tốt: toàn bộ bên ngoài xe (góc trước, góc sau, sườn trái, sườn phải, **trần xe**) + cốp + biển số/VIN
  + cận cảnh từng vết. **Không cần chụp nội thất.** Thiếu ảnh → AI trả về danh sách
  cần bổ sung thay vì đoán mò (nguyên tắc: thiếu ảnh = thiếu căn cứ).
- **Chưa biên dịch trên máy agent** (máy agent không có Java/Maven). Code viết theo đúng
  chuẩn Spring Boot 3.3.5 / Java 17; nếu `mvn spring-boot:run` báo lỗi, copy toàn bộ
  log lỗi gửi lại để sửa.

## Mức giá tham chiếu (nguồn MoMo — Bảo hiểm thân vỏ ô tô)

Nguồn: https://www.momo.vn/bao-hiem-o-to/than-vo (truy cập 19/11/2026).

## Bảng giá tham chiếu — AI định giá theo bộ phận × mức độ, KHÔNG theo loại xe

Giá bồi thường **không phụ thuộc hãng/model xe**: cùng bộ phận + cùng mức độ thì
cùng một giá, dù là Seltos hay Everest. Căn cứ định giá duy nhất của AI là
**`src/main/resources/price-table.json`** — bảng giá tổng hợp từ **20 nguồn uy
tín** (MoMo, GTX Auto Care, Hoàng Gia Phát, Thiên Minh, Gia Đình Auto, Ô tô Mỹ
Đình THC, GoGara, Thành Nam Auto, 1CAR Gara, Cao Sang Auto, VietnamNet, Phúc
Việt Auto), gồm **33 mức giá cho 12 bộ phận** (cản, cửa, capo, trần xe, cốp/đuôi xe, tai
xe, đèn pha, đèn hậu, kính chắn gió, gương, khung sườn, động cơ thủy kích) × 3
mức độ (sơn dặm / gò sơn / thay mới), kèm 4 mốc kiểm tra tổng (va quẹt nhỏ
2–3tr, va chạm nặng 30–80tr, thủy kích 20–60tr, sơn toàn xe 12–35tr). Mỗi mức
ghi rõ độ tin cậy (`cao` = nhiều nguồn khớp nhau, `trung bình` = ước tính theo
mặt bằng chung, cần thẩm định viên xác nhận).

Cách AI dùng bảng này (đã cấu hình trong System Prompt của `GeminiService`,
mục 6 — đọc kỹ trước khi sửa):

1. **Ảnh mẫu REF_xx chỉ để nhận diện** bộ phận + mức độ (so sánh hình ảnh).
   Giá ghi trên ảnh mẫu là **tổng tiền cả vụ** của case MoMo, KHÔNG được lấy
   làm giá của 1 vết.
2. Mỗi vết: xác định bộ phận + mức độ → tra bảng → chọn **mức giá hợp lí
   nhất trong khoảng** (gần min nếu nhẹ, giữa khoảng nếu trung bình, gần max
   nếu nặng), ghi rõ cách chọn trong `referenceComparisonNote`.
3. **Không nhân hệ số theo xe**: xe sang/nhập khẩu, đèn LED/laser/adaptive,
   cảm biến ADAS, khung biến dạng nặng mà vượt bảng thì giải thích và đặt
   `requiresHumanReview = true`, không tự bịa hệ số.
4. Tính năng **Gợi ý giá** (ảnh mẫu mới) cũng dùng bảng này: ảnh mẫu cũ chỉ để
   xác định bộ phận + mức độ, giá lấy từ bảng.

Muốn cập nhật giá: sửa `price-table.json` rồi khởi động lại app là có hiệu lực
(`PriceTableService` nạp file lúc chạy; nếu file lỗi thì tự dùng bảng rút gọn
để hệ thống vẫn chạy). `README` này liệt kê đầy đủ 20 nguồn + URL trong file
JSON (mục `sources`).

## Bảng giá theo chi tiết cấu thành (từ 30/11/2026)

Mỗi bộ phận được chia thành các **chi tiết cấu thành** (khung vỏ / kính-gioăng
/ cơ khí-điện tử / nội thất) trong **`src/main/resources/component-table.json`**
— 55 chi tiết cho 11 bộ phận, mỗi chi tiết có giá phụ tùng thay mới + công
tháo lắp/gò + sơn (tổng hợp từ 33 nguồn: 1CAR Gara, Ô tô Mỹ Đình THC, Thiên
Minh, Mcar Pro, Thanh Phong Auto, Mytour, Auto HC 579, Sửa Chữa Ô Tô TPHCM,
báo giá sửa xe thật của THC, quy tắc bảo hiểm PVI + Bảo Việt, chuẩn giám định
quốc tế Mitchell/CCC + position statement của Nissan/Stellantis...).

Cách AI định giá mới: mỗi vết hư liệt kê từng chi tiết bị hư → quyết **SỬA
(gò/sơn/hàn)** hay **THAY MỚI** theo ngưỡng (vỏ kim loại biến dạng <30–40%
chưa gãy gân → sửa; nhựa/kính/gioăng vỡ → thay; chi phí sửa >50% giá thay →
thay theo quy tắc PVI; thanh gia cường cong → thay; vỏ cản vùng radar ≤25cm
không sửa theo chuẩn hãng; clips/keo dán dùng 1 lần) → tiền chi tiết = phụ
tùng + công + sơn; thay mới panel phải sơn cả trong + ngoài (×2,5); màu khó
2 lớp cộng sơn lan panel kề 50%, màu 3 lớp (ngọc trai, pha lê) 70%. Backend
vẫn chốt từng khoản về nấc min/giữa/max của bảng chi tiết và bỏ phiếu 5 lần
chạy (giá từng khoản lấy trung vị); tổng vết = tổng các chi tiết, đối chiếu ngược với bảng bộ phận ×
mức độ ở trên. Thiệt hại gián tiếp (mất zin, hư ẩn cần tháo kiểm tra, thời
gian nằm xưởng) hiển thị riêng dạng tham khảo, không tính vào bồi thường.
Chi tiết chưa có giá công khai (khung xương cửa bán rời — thực tế không bán
rời, thay cả vỏ cửa; loa cửa zin; tấm cách nhiệt capo; crash box) để 0đ +
ghi "cần báo giá hãng". Xe điện nghi chạm pin → gắn cờ kiểm tra điện áp cao
trực tiếp, không định giá pin qua ảnh.

Khấu hao theo đời xe áp **chỉ vào tiền phụ tùng của chi tiết thay mới** theo
bảng Bảo Việt gốc: dưới 3 năm 0%, 3–<6 năm 15%, 6–<10 năm 25%, 10–<15 năm
35%, từ 15 năm 50% (kính chắn gió + gương không khấu hao; công và sơn không
khấu hao).

## Lưu trữ giá bằng SQLite (`db/`)

Toàn bộ thông tin giá (bảng giá, nguồn, mốc tổng, 14 case MoMo, 42 ảnh mẫu)
còn được lưu trong SQLite để tra cứu, đối chiếu và dùng lại ở nơi khác:

| File | Để làm gì |
|---|---|
| `db/price-data.db` | File SQLite dùng ngay — mở bằng **DB Browser for SQLite** (miễn phí) hoặc `sqlite3 price-data.db` |
| `db/price-data.sql` | Schema + toàn bộ INSERT — xem/sửa bằng tay, nạp lại bằng `sqlite3 price-data.db < price-data.sql` |
| `db/build-price-db.py` | Script sinh lại cả 2 file trên từ `price-table.json` + 14 case MoMo: `python3 db/build-price-db.py` |

Các bảng:

- `meta` — phiên bản, ngày cập nhật, tiền tệ, phạm vi áp dụng.
- `price_sources` — 20 nguồn uy tín (tên, link, dùng cho mục nào).
- `price_items` — 33 mức giá: 12 bộ phận × 3 mức độ, kèm `confidence`
  (`cao` = nhiều nguồn khớp nhau, `trung bình` = ước tính theo mặt bằng chung).
- `case_level_anchors` — 4 mốc kiểm tra tổng (va quẹt nhỏ, va chạm nặng,
  thủy kích, sơn toàn xe).
- `reference_cases` — 14 case thực tế MoMo (hãng bảo hiểm, xe, bộ phận, mức
  độ, mô tả, **tổng tiền bồi thường cả vụ**, phí bảo hiểm/năm).
- `reference_photos` — 42 ảnh mẫu (3 ảnh/case, mã `REF_xx` / `REF_xxb` /
  `REF_xxc`, trỏ tới file thật trong `storage/reference-damages/`).

Ví dụ tra cứu:

```sql
-- Giá sơn/gò/thay cản trước theo mức độ
SELECT severity, action, min_vnd, max_vnd FROM price_items
WHERE part = 'Cản trước / Cản sau' ORDER BY severity;

-- Case bồi thường cao nhất
SELECT ref_id, vehicle, part, compensation_vnd FROM reference_cases
ORDER BY compensation_vnd DESC LIMIT 5;

-- 3 ảnh của 1 case
SELECT ref_id, file_name FROM reference_photos WHERE case_ref = 'REF_05';
```

Lưu ý: app hiện vẫn đọc giá từ `price-table.json` lúc chạy (đơn giản, sửa là
xong); file SQLite này là **kho lưu trữ/tra cứu** dùng chung một nguồn dữ liệu,
không phải database vận hành của app. Nếu muốn app đọc giá thẳng từ SQLite
thay cho JSON thì bảo em nối tiếp.

## Lưu trữ ảnh xe (`storage/`)

Ảnh xe chia 3 folder riêng, mỗi folder có file `README.md` mô tả:

| Folder | Chứa gì | Ai ghi | Có commit không |
|---|---|---|---|
| `storage/reference-damages/` | Ảnh mẫu đối chiếu (105 ảnh: 4 ảnh test + 42 ảnh case MoMo thật + REF_19 Mercedes + REF_20 VF3 + REF_21 Porsche + REF_22 Audi + REF_23 VF3 vàng + REF_24 RAV4 + REF_25 Quoris + REF_26 VF5 lũ + REF_27 Brio + REF_28 Fortuner + REF_29–36 Quang Đức + REF_37 S400 hóa đơn hãng) + file `.json` metadata từng ảnh | Agent chuẩn bị sẵn, user thả thêm ảnh vào rồi bấm **Quét folder** | **Có** — đây là dữ liệu mẫu của hệ thống |
| `storage/vehicles/<BIỂN-SỐ>/` | Ảnh gốc của xe lúc mua bảo hiểm (xe chưa hư hại), để đối chiếu vết cũ/mới | App tự lưu khi đăng ký hồ sơ xe | **Không** — dữ liệu thật của khách, chỉ giữ `README.md` |
| `storage/claims/<MÃ-HỒ-SƠ>/` | Ảnh gốc khách gửi khi yêu cầu thẩm định (đúng bộ ảnh của hồ sơ đó) | App tự lưu sau bước xác minh danh tính, đường dẫn ghi trong `claimPhotoPaths` của hồ sơ | **Không** — dữ liệu thật của khách, chỉ giữ `README.md` |

App tự tạo đủ 3 folder khi khởi động (`DataSeeder`). Ảnh gửi cho AI chỉ là
bản resize (tối đa 1024px); ảnh gốc chất lượng đầy đủ luôn nằm trong 2 folder
`vehicles/` và `claims/` để đối soát lại sau này. Hồ sơ bị từ chối ở bước xác
minh danh tính thì ảnh không được lưu.

### 14 case thực tế đã đưa vào kho ảnh mẫu (REF_05–REF_18, 42 ảnh)

Trang MoMo có mục **"Một số trường hợp thực tế"** — mỗi case gồm **3 ảnh** thiệt hại
thật (nhiều góc khác nhau của cùng 1 vụ) + phí bảo hiểm + phí bồi thường. Cả
**42 ảnh** đã được tải về `storage/reference-damages/` (kèm file metadata `.json`
cùng tên để quét folder nhận đủ giá ngay) và seed sẵn trong `DataSeeder`.
3 ảnh của 1 case chia sẻ cùng mức giá bồi thường, đánh mã `REF_xx` (ảnh chính),
`REF_xxb` (ảnh 2), `REF_xxc` (ảnh 3) — nhiều góc giúp AI đối chiếu đúng vết hơn,
và vì mỗi vết chỉ khớp với 1 ảnh mẫu nên tổng tiền không bị tính trùng.

### Case ngoài MoMo (REF_19)

- **REF_19 · Mercedes-Benz GLC200 (MIC + OPES) · "Thân xe (trầy xước nhiều
  vết)" · Mức 1 · 8.200.000đ** — case thực tế Tuổi Trẻ (10/2026): xe bị cào
  xước 7 vị trí trên thân xe. Chi phí sửa chữa thực tế 8.200.000đ (chủ xe trả
  2.000.000đ, bảo hiểm MIC + OPES trả 6.200.000đ); giám định thiệt hại
  6.862.000đ. Báo giá hãng 127,6 triệu và yêu cầu bồi thường 470 triệu đã bị
  tòa bác — không dùng 2 số đó. 7 vị trí ≈ 1,17 triệu/vị trí, khớp khoảng sơn
  dặm 1 chi tiết trong bảng giá tham chiếu. Ảnh là cận cảnh vết xước trên hông
  sau (không lấy 2 ảnh còn lại của bài báo vì người chiếm gần hết khung hình,
  vết xước mờ — ảnh mẫu phải thấy rõ vết thì AI mới đối chiếu đúng).

Đã kiểm tra nhưng **không đưa vào kho**: bài báo giá sửa BMW 320i bị tai nạn
của Gara Mỹ Đình THC (tổng 41,2tr phục hồi / 65,1tr thay mới, có báo giá chi
tiết từng món như cản trước 7,5tr) — ảnh duy nhất trong bài là xe đang sửa
trong gara, capo mở, **không thấy vết hư hại** nên không làm ảnh mẫu được; và
vụ Hyundai Accent bị cây đổ (VietnamNet, báo giá 116,5tr) — ảnh là ảnh minh
họa, số tiền đang tranh chấp tại tòa. Nguyên tắc: chỉ ảnh nào thấy rõ vết hư
hại thật + có số tiền sửa/bồi thường xác thực mới vào kho; ảnh minh họa hoặc
ảnh không thấy vết sẽ làm giảm độ chính xác chứ không tăng.

| Mã | Xe / vụ việc | Vùng hư hại chính | Mức | Bồi thường |
|---|---|---|---|---|
| REF_05 | Kia Seltos 2024 — ngập nước, hư động cơ | Động cơ (thủy kích) | 3 | 42.000.000đ |
| REF_06 | Kia Carnival 2024 — lùi xe bãi đỗ | Đuôi xe (cản sau) | 3 | 32.000.000đ |
| REF_07 | Honda HR-V 2024 — va xe máy, trầy + móp nhẹ | Thân xe | 2 | 14.000.000đ |
| REF_08 | Mitsubishi Xpander 2024 — va xe máy, vỡ đèn pha phải | Đầu xe + đèn pha | 3 | 13.200.000đ |
| REF_09 | Toyota Fortuner 2022 — phá hoại đỗ qua đêm | Toàn thân + gương | 2 | 22.500.000đ |
| REF_10 | Toyota Camry 2023 — chuyển làn va xe khác | Cửa xe | 2 | 25.000.000đ |
| REF_11 | Honda CR-V 2023 — lùi bãi đỗ | Cản sau + đèn hậu | 2 | 28.000.000đ |
| REF_12 | VinFast VF5 2024 — va trụ bê tông | Đầu xe | 2 | 8.500.000đ |
| REF_13 | VinFast VF9 2024 — va mạnh quốc lộ | Đầu xe + thân xe | 3 | 58.000.000đ |
| REF_14 | Toyota Innova 2021 — rơi vật, móp capo | Nắp capo | 2 | 12.000.000đ |
| REF_15 | Mazda 2 2022 — trầy nhẹ vỉa hè | Thân xe | 1 | 4.500.000đ |
| REF_16 | VinFast VF3 2024 — cản trước bong sơn | Cản trước | 2 | 6.800.000đ |
| REF_17 | Kia Cerato 2022 — trầy xước TTTM | Thân xe | 1 | 6.800.000đ |
| REF_18 | Ford Everest 2022 — va mạnh cao tốc | Đầu xe | 3 | 75.000.000đ |

> ⚠️ Lưu ý quan trọng: "phí bồi thường" của mỗi case là **TỔNG tiền cả vụ**
> (toàn bộ thiệt hại của vụ đó), được gán cho vùng hư hại chính — không phải
> bảng giá sửa chữa theo từng món. VD: Seltos 42tr là toàn bộ chi phí sửa động
> cơ ngập nước; Fortuner 22,5tr là sơn lại toàn thân + thay gương. AI đối chiếu
> vết hư hại với case gần nhất và đề xuất theo tổng tiền case đó; giám định viên
> vẫn chốt cuối cùng.

### Mức miễn thường + neo giá thị trường

| Hạng mục | Giá trị tham chiếu | Dùng trong app |
|---|---|---|
| Mức miễn thường | 500.000–2.000.000đ/vụ | Ô **Mức miễn thường** ở tab Cài đặt (mặc định 500.000đ/vụ, đặt 0 nếu hợp đồng không có). Hệ thống tự trừ khỏi tổng thiệt hại: thực nhận = max(0, tổng − miễn thường). VD trên trang: thiệt hại 8.000.000đ, miễn thường 500.000đ → hãng trả 7.500.000đ |
| Va quẹt nhỏ | 2–3 triệu đồng | Neo giá trong system prompt của Gemini (vượt xa khoảng thì phải giải thích + chuyển giám định viên) |
| Va chạm nặng | 30–80 triệu đồng | Như trên |
| Thủy kích (ngập nước động cơ) | 20–60 triệu đồng (VD thực tế: Kia Seltos 2024 — 42.000.000đ) | Như trên |
| Phí bảo hiểm thân vỏ | 1,4%–2,0%/năm giá trị xe (VD: xe 800tr → phí từ 8tr/năm) | Chỉ để tham khảo, KHÔNG dùng để định giá thiệt hại |

> 2 ảnh infographic trên trang MoMo (bảng phí theo giá trị xe, công thức tính
> phí) là **phí bảo hiểm/năm, không phải giá sửa xe** — nên KHÔNG đưa vào kho
> ảnh mẫu.

## Gợi ý giá cho ảnh mẫu mới

Ảnh mẫu mới (thả vào folder rồi quét, hoặc lưu từ hồ sơ thẩm định) chưa có giá chuẩn: vào tab
**Kho ảnh mẫu** → bấm **✏️ Sửa** → **🤖 Gợi ý giá theo ảnh cũ**. Gemini sẽ so
ảnh mới với các ảnh mẫu cũ đã có giá, trả về mẫu tương đương nhất + giá đề xuất
+ độ giống nhau — kiểm tra rồi bấm **Lưu** mới đưa vào kho chính thức. Nếu không
có ảnh cũ nào tương đương, hệ thống báo rõ và KHÔNG đoán giá. Ảnh trùng nội dung
(cùng ảnh, khác tên file) sẽ bị chặn ngay lúc quét/upload nhờ mã SHA-256.
