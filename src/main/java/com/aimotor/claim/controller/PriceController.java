package com.aimotor.claim.controller;

import com.aimotor.claim.service.PriceTableService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Goi y gia theo bang gia tham chieu (bo phan x muc do) — dung cho man hinh
 * chinh sua bao cao: giam dinh vien doi muc do/bo phan thi gia tu goi y theo
 * bang (3 nac min/giua/max), van sua tay duoc. Tra cuu bang gia o backend nen
 * tra loi ngay, khong can goi AI.
 *
 * Them bang bao gia phu tung theo dung dong xe (hang + model da xac nhan):
 * man hinh chinh sua hien bang gia cua dung dong xe do va tai duoc file
 * docx bao gia co ghi loai xe / hang / dong xe.
 */
@RestController
@RequestMapping("/api/prices")
public class PriceController {

    private final PriceTableService priceTableService;

    public PriceController(PriceTableService priceTableService) {
        this.priceTableService = priceTableService;
    }

    @GetMapping("/suggest")
    public PriceSuggestion suggest(@RequestParam("partName") String partName,
                                   @RequestParam("severityLevel") int severityLevel,
                                   @RequestParam(value = "segment", required = false) String segment) {
        boolean luxury = com.aimotor.claim.service.VehicleSegment.isLuxuryLabel(segment);
        long[] anchors = priceTableService.anchorsFor(partName, severityLevel, luxury);
        if (anchors == null) {
            return new PriceSuggestion(false, partName, severityLevel, null, null, null, null);
        }
        String canon = priceTableService.canonicalPart(partName);
        return new PriceSuggestion(true, canon != null ? canon : partName, severityLevel,
                anchors[0], anchors[1], anchors[2],
                priceTableService.actionFor(partName, severityLevel, luxury));
    }

    /** Gia goi y theo bang: 3 nac min / giua / max + cach sua de xuat cua (bo phan x muc do). */
    public record PriceSuggestion(boolean found, String part, int severityLevel,
                                  Long minVnd, Long midVnd, Long maxVnd, String action) {
    }

    /** Bang bao gia phu tung cua dung dong xe (JSON) cho man hinh chinh sua bao cao. */
    @GetMapping("/model-sheet")
    public PriceTableService.ModelPriceSheet modelSheet(
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "model", required = false) String model) {
        return priceTableService.modelPriceSheet(brand, model);
    }

    /** Tai file docx bao gia phu tung cua dung dong xe, co ghi loai xe / hang / dong xe / nam. */
    @GetMapping("/model-sheet.docx")
    public ResponseEntity<byte[]> modelSheetDocx(
            @RequestParam(value = "brand", required = false) String brand,
            @RequestParam(value = "model", required = false) String model,
            @RequestParam(value = "vehicleType", required = false) String vehicleType,
            @RequestParam(value = "year", required = false) String year,
            @RequestParam(value = "plate", required = false) String plate) throws Exception {
        PriceTableService.ModelPriceSheet sheet = priceTableService.modelPriceSheet(brand, model);
        byte[] docx = buildDocx(sheet, brand, model, vehicleType, year, plate);
        String fileName = "bao-gia-phu-tung-" + (sheet.found() ? sheet.modelKey() : "dong-xe") + ".docx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .body(docx);
    }

    // ---- Tao file .docx toi thieu (zip OOXML) khong can thu vien ngoai ----

    private byte[] buildDocx(PriceTableService.ModelPriceSheet sheet, String brand, String model,
                             String vehicleType, String year, String plate) throws Exception {
        String today = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        StringBuilder body = new StringBuilder();
        body.append(paragraph("BÁO GIÁ PHỤ TÙNG THEO DÒNG XE", true, 32));
        body.append(paragraph("Loại xe: " + text(vehicleType) + "   ·   Hãng: " + text(brand)
                + "   ·   Dòng xe: " + text(model) + (year != null && !year.isBlank() ? " " + year : "")
                + (plate != null && !plate.isBlank() ? "   ·   Biển số: " + plate : ""), false, 24));
        if (sheet.found()) {
            body.append(paragraph("Dòng xe trong bảng giá: " + sheet.modelLabel()
                    + "   ·   Bảng giá thật v" + sheet.tableVersion()
                    + " (cập nhật " + sheet.tableUpdated() + ")   ·   Ngày xuất: " + today, false, 22));
        } else {
            body.append(paragraph("Dòng xe này chưa có trong bảng giá thật theo dòng xe — "
                    + "cần báo giá theo VIN từ đại lý/nhà phân phối. Ngày xuất: " + today, false, 22));
        }
        body.append(paragraph("Giá dưới đây là giá phụ tùng thay mới (Mức 10 = 100%). "
                + "Giá 1 vết = giá bộ phận × % mức độ hư hại + công/sơn thực tế. "
                + "Ô trống là không có giá công khai, không suy giá từ xe khác.", false, 22));
        if (sheet.found()) {
            body.append("<w:tbl><w:tblPr><w:tblBorders>"
                    + "<w:top w:val=\"single\" w:sz=\"4\"/><w:left w:val=\"single\" w:sz=\"4\"/>"
                    + "<w:bottom w:val=\"single\" w:sz=\"4\"/><w:right w:val=\"single\" w:sz=\"4\"/>"
                    + "<w:insideH w:val=\"single\" w:sz=\"4\"/><w:insideV w:val=\"single\" w:sz=\"4\"/>"
                    + "</w:tblBorders></w:tblPr>");
            body.append(row(new String[]{"Bộ phận", "Giá phụ tùng (VND)", "Loại hàng", "Nguồn / ghi chú"}, true));
            for (PriceTableService.ModelPriceDetail d : sheet.rows()) {
                String price = d.missing() ? "Không có giá công khai — báo giá theo VIN"
                        : (d.minVnd() == d.maxVnd() ? money(d.minVnd())
                                : money(d.minVnd()) + " – " + money(d.maxVnd()));
                String kind = switch (d.kind() == null ? "" : d.kind()) {
                    case "genuine" -> "Chính hãng";
                    case "replacement" -> "Hàng thay thế";
                    default -> d.kind() == null ? "" : d.kind();
                };
                String srcNote = (d.source() == null ? "" : d.source())
                        + (d.note() != null && !d.note().isBlank() ? " — " + d.note() : "");
                body.append(row(new String[]{d.partLabel(), price, kind, srcNote}, false));
            }
            body.append("</w:tbl>");
        }
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body>" + body + "</w:body></w:document>";
        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" "
                + "ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "</Types>";
        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" "
                + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" "
                + "Target=\"word/document.xml\"/></Relationships>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "[Content_Types].xml", contentTypes);
            put(zip, "_rels/.rels", rels);
            put(zip, "word/document.xml", document);
        }
        return out.toByteArray();
    }

    private void put(ZipOutputStream zip, String name, String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private String paragraph(String text, boolean bold, int halfPoints) {
        return "<w:p><w:r><w:rPr>" + (bold ? "<w:b/>" : "")
                + "<w:sz w:val=\"" + halfPoints + "\"/></w:rPr>"
                + "<w:t xml:space=\"preserve\">" + esc(text) + "</w:t></w:r></w:p>";
    }

    private String row(String[] cells, boolean header) {
        StringBuilder sb = new StringBuilder("<w:tr>");
        for (String c : cells) {
            sb.append("<w:tc>").append(paragraph(c == null ? "" : c, header, 20)).append("</w:tc>");
        }
        return sb.append("</w:tr>").toString();
    }

    private String text(String s) {
        return s == null || s.isBlank() ? "—" : s.trim();
    }

    private String money(long v) {
        return String.format("%,d", v).replace(',', '.') + " đ";
    }

    private String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
