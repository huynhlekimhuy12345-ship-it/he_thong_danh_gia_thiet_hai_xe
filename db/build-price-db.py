#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Sinh SQLite luu thong tin gia cho AI Motor Claim Assessor.
Chay:  python3 db/build-price-db.py
Ra:    db/price-data.sql  (schema + INSERT, de xem/sua bang tay)
       db/price-data.db   (file SQLite dung ngay, mo bang DB Browser for SQLite)

Nguon du lieu:
  - src/main/resources/price-table.json       : bang gia 33 muc + 20 nguon + 4 moc tong
  - src/main/resources/model-price-table.json : bang gia that theo tung dong xe, 49 model, 139 gia + 278 o trong bao gia theo VIN
  - Bang CASES ben duoi                     : 14 case thuc te MoMo (42 anh, 3 anh/case)
"""
import json
import os
import sqlite3
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DB_DIR = os.path.join(ROOT, "db")
SQL_PATH = os.path.join(DB_DIR, "price-data.sql")
DB_PATH = os.path.join(DB_DIR, "price-data.db")

# ---------------------------------------------------------------- 14 case MoMo
# ref = ma anh chinh; insurer = hang bao hiem (suy tu ten file tren CDN MoMo);
# compensation_vnd = TONG tien ca vu (gan cho vung hu hai chinh, KHONG phai gia theo mon);
# premium_vnd = phi bao hiem than vo / nam.
CASES = [
    ("REF_05", "PVI", "Kia Seltos 2024", "Động cơ (thủy kích)", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Đi qua đoạn đường ngập nước, động cơ bị thủy kích.", 42_000_000, 7_110_000, "ref-05-seltos-thuy-kich"),
    ("REF_06", "PVI", "Kia Carnival 2024", "Đuôi xe (cản sau)", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Lùi xe trong bãi đỗ đông, va chạm xe phía sau, hư hỏng đuôi xe.", 32_000_000, 11_300_000, "ref-06-carnival-duoi-xe"),
    ("REF_07", "PVI", "Honda HR-V 2024", "Thân xe (trầy xước, móp nhẹ)", 2, "Mức 2: Móp vừa",
     "Va chạm nhẹ với xe máy trong hẻm, thân xe trầy xước, móp nhẹ.", 14_000_000, 7_100_000, "ref-07-hrv-tray-xuoc"),
    ("REF_08", "PJICO", "Mitsubishi Xpander 2024", "Đầu xe + Đèn pha phải", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va chạm với xe máy ban đêm, đầu xe móp + vỡ đèn pha phải.", 13_200_000, 5_006_000, "ref-08-xpander-den-pha"),
    ("REF_09", "PJICO", "Toyota Fortuner 2022", "Toàn thân + Gương chiếu hậu", 2, "Mức 2: Móp vừa",
     "Bị phá hoại qua đêm, trầy xước toàn thân + vỡ gương chiếu hậu.", 22_500_000, 7_790_000, "ref-09-fortuner-toan-than"),
    ("REF_10", "PJICO", "Toyota Camry 2023", "Cửa xe", 2, "Mức 2: Móp vừa",
     "Va chạm khi chuyển làn, hư hỏng cửa xe.", 25_000_000, 18_200_000, "ref-10-camry-cua-xe"),
    ("REF_11", "Bảo Việt", "Honda CR-V 2023", "Cản sau + Đèn hậu", 2, "Mức 2: Móp vừa",
     "Lùi xe trong bãi đỗ, va chạm xe phía sau, cản sau + đèn hậu.", 28_000_000, 11_400_000, "ref-11-crv-can-sau"),
    ("REF_12", "Bảo Việt", "VinFast VF5 2024", "Đầu xe (trầy xước, móp)", 2, "Mức 2: Móp vừa",
     "Va chạm cột bê tông trong bãi đỗ xe, đầu xe trầy xước, móp.", 8_500_000, 6_050_000, "ref-12-vf5-dau-xe"),
    ("REF_13", "Bảo Việt", "VinFast VF9 2024", "Đầu xe + Thân xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va chạm mạnh trên cao tốc, hư hỏng nặng đầu xe + thân xe.", 58_000_000, 18_600_000, "ref-13-vf9-dau-than"),
    ("REF_14", "GIC", "Toyota Innova 2021", "Nắp capo", 2, "Mức 2: Móp vừa",
     "Vật rơi từ trên cao, nắp capo móp + trầy xước nhẹ.", 12_000_000, 7_400_000, "ref-14-innova-capo"),
    ("REF_15", "DBV", "Mazda 2 2022", "Thân xe (trầy xước nhẹ)", 1, "Mức 1: Xước nhẹ",
     "Trầy xước nhẹ khi đỗ xe trên vỉa hè.", 4_500_000, 5_094_000, "ref-15-mazda2-tray-nhe"),
    ("REF_16", "DBV", "VinFast VF3 2024", "Cản trước (trầy xước, bong sơn)", 2, "Mức 2: Móp vừa",
     "MoMo không có mô tả cho case này - mô tả theo ảnh: cản trước trầy xước, bong sơn.", 6_800_000, 3_300_000, "ref-16-vf3"),
    ("REF_17", "Liberty", "Kia Cerato 2022", "Thân xe (trầy xước)", 1, "Mức 1: Xước nhẹ",
     "Trầy xước thân xe trong bãi đỗ xe trung tâm thương mại.", 6_800_000, 5_800_000, "ref-17-cerato-tray-xuoc"),
    ("REF_18", "Bảo Long", "Ford Everest 2022", "Đầu xe (hư hỏng nghiêm trọng)", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va chạm mạnh trên cao tốc với xe phía trước, đầu xe hư hỏng nghiêm trọng.", 75_000_000, 7_079_000, "ref-18-everest-dau-xe"),
    # Case ngoai MoMo: chi co 1 anh (tham so thu 11 = so anh, mac dinh 3)
    ("REF_19", "MIC + OPES", "Mercedes-Benz GLC200", "Thân xe (trầy xước nhiều vết)", 1, "Mức 1: Xước nhẹ",
     "Bị cào xước 7 vị trí trên thân xe (cửa, hông sau). Chi phí sửa chữa thực tế 8.200.000đ; giám định thiệt hại 6.862.000đ. Báo giá hãng 127,6 triệu và yêu cầu 470 triệu đã bị tòa bác.", 8_200_000, None, "ref-19-merc-glc200-tray-xuoc", 1),
    # Case Facebook (30/11/2026): REF_20 tien bao hiem da chi tra that; REF_21/22 la bao gia hang xe sang (chi chuan muc do)
    ("REF_20", "Tasco", "VinFast VF 3 (năm sx 2026)", "Đầu xe + Đèn pha trái", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va chạm liên hoàn 3 xe, hư góc trước trái (vỡ đèn pha, móp tai xe, hở cản trước). Đề xuất sửa gara Ô tô Điện Thăng Long 7.086.905đ (chưa VAT), bảo hiểm chi trả 100%, chủ xe trả khấu trừ 540.000đ.", 7_086_905, 5_000_000, "ref-20-vf3-dau-xe-den-pha", 1),
    ("REF_21", "Liberty (đang làm hồ sơ)", "Porsche Panamera", "Cánh cửa", 2, "Mức 2: Móp vừa",
     "Móp lõm sâu + rách sơn mép dưới cửa trước bên phụ và tai xe. Báo giá hãng Prestige Sports Cars 238.250.692đ gồm VAT (giá xe sang — chỉ chuẩn mức độ, không dùng làm giá).", 238_250_692, None, "ref-21-porsche-panamera-cua", 1),
    ("REF_22", "Không nêu tên", "Audi A8 2023", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va chạm với xe khách, hư góc trước trái (cản, đèn pha, tai xe). Báo giá Audi HCM 428.068.800đ (giá xe sang — chỉ chuẩn mức độ, không dùng làm giá). Ảnh hiện trường, vết hư bị che một phần.", 428_068_800, None, "ref-22-audi-a8-dau-xe", 1),
    # Case vong 2 (30/11/2026): REF_23 bao gia hang so bo; REF_24 bao gia 2018 da nop tien; REF_25/26 ton that toan bo (chi chuan muc do)
    ("REF_23", "Chưa rõ (báo giá hãng)", "VinFast VF3 (vàng)", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Vỡ đầu xe góc trước phải, nổ túi khí lái. Báo giá sơ bộ chính hãng VinFast 34.094.405đ gồm VAT (chưa gồm sửa pin dự kiến ~7tr).", 34_094_405, None, "ref-23-vf3-vang-dau-xe", 3),
    ("REF_24", "Bên gây tai nạn nộp tiền", "Toyota RAV4 Limited", "Trần xe / Nóc xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Bị xe tải lật đè: trần bẹp, kính chắn gió vỡ nát, cột A cong, capo móp. Báo giá Toyota Hải Phòng 244.599.850đ gồm VAT (2018), bên gây tai nạn đã nộp đủ. Tổng gồm kính/nội thất — chỉ chuẩn mức độ.", 244_599_850, None, "ref-24-rav4-tran-xe", 1),
    ("REF_25", "VBI", "Kia Quoris", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va container nát đầu xe + cửa/hông trước phải. VBI đã chi trả tổn thất toàn bộ 1.479.500.000đ (không phải chi phí sửa từng bộ phận — chỉ chuẩn mức độ).", 1_479_500_000, None, "ref-25-quoris-dau-xe", 1),
    ("REF_26", "MIC", "VinFast VF5 Plus", "Toàn bộ xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Bị lũ cuốn phủ kín bùn, biến dạng gần hoàn toàn. MIC chấp thuận tổn thất toàn bộ 468.000.000đ (460tr giá trị xe + 8tr cẩu kéo — chỉ chuẩn mức độ).", 468_000_000, None, "ref-26-vf5-lu-cuon", 1),
    # Case vong 3 (01/12/2026): REF_27 bao gia chinh thuc THC; REF_28 bao gia in gara Hung Toi (dai tu ca vu);
    # REF_29-35 anh hu that Garage Quang Duc, tien la uoc tinh gara "~" (chua co hoa don) — ghi ro trong mo ta
    ("REF_27", "Gara Ô tô Mỹ Đình THC (báo giá)", "Honda Brio", "Hông xe (tai + cửa + gương)", 2, "Mức 2: Móp vừa",
     "Tai xe, 2 cánh cửa, hông xe và gương bên lái dập/móp, khung xương vòng lốp chùn thủng. Báo giá chính thức 09/05/2020: 36.000.000đ trước thuế (công 29.400.000đ + phụ tùng 6.600.000đ).", 36_000_000, None, "ref-27-brio-hong-xe", 3),
    ("REF_28", "Gara Auto Hùng Tới (báo giá in)", "Toyota Fortuner", "Đầu xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Nát toàn bộ đầu xe, kính chắn gió nứt vỡ, phải cẩu lên xe sàn. Báo giá in CÔNG TY TNHH HÙNG TỜI 322.340.000đ (gồm đại tu cơ khí/khung, chưa xác minh đã thanh toán — chỉ chuẩn mức độ).", 322_340_000, None, "ref-28-fortuner-nat-dau", 2),
    ("REF_29", "Garage Quang Đức (ước tính)", "Mercedes-Benz GLC300", "Nắp cốp + Kính hậu", 2, "Mức 2: Móp vừa",
     "Móp nắp cốp, vỡ mất kính hậu. Chi phí gara công bố ~10.700.000đ (gò cốp ~1,5tr + sơn ~1,2tr + kính hậu ~8tr) — ước tính gara, chưa có hóa đơn.", 10_700_000, None, "ref-29-glc300-mop-cop", 5),
    ("REF_30", "Garage Quang Đức (ước tính)", "Hyundai Tucson 2021", "Hông xe + Cửa sau + Cản sau", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Nát hông bên lái, rách cửa sau, cản sau + đèn hậu hư nặng, gầm sau hư. Chi phí gara công bố ~hơn 80.000.000đ, sửa 17 ngày — ước tính gara, chưa có hóa đơn.", 80_000_000, None, "ref-30-tucson-nat-hong", 7),
    ("REF_31", "Garage Quang Đức (ước tính)", "Beijing X7", "Đầu xe + Đèn pha + Cản trước", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va chạm phần đầu: cản trước rách treo, đèn chiếu sáng vỡ, radar calang + lốp trước hư. Chi phí gara công bố ~28.000.000đ, sửa 6 ngày — ước tính gara, chưa có hóa đơn.", 28_000_000, None, "ref-31-beijing-x7-dau-xe", 5),
    ("REF_32", "Garage Quang Đức (ước tính)", "Toyota Camry 2.4G (2012)", "Đuôi xe + Đèn hậu", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Dập nát phần đuôi: nắp cốp + khoang cốp biến dạng, đèn hậu hai bên vỡ, cản sau móp rách. Chi phí gara công bố ~hơn 20.000.000đ, sửa 5 ngày — ước tính gara, chưa có hóa đơn.", 20_000_000, None, "ref-32-camry-dap-duoi", 5),
    ("REF_33", "Garage Quang Đức (ước tính)", "Mazda2", "Tai xe + Cửa xe + Đèn pha", 2, "Mức 2: Móp vừa",
     "Va chạm bên lái: cửa trước lái móp nhăn sâu, tai xe biến dạng, đèn lái nứt, góc cản rách. Chi phí gara công bố ~gần 8.000.000đ, sửa 4 ngày — ước tính gara, chưa có hóa đơn.", 8_000_000, None, "ref-33-mazda2-mop-hong", 5),
    ("REF_34", "Garage Quang Đức (ước tính)", "Mazda CX5 2018", "Đầu xe + Đèn pha + Tai xe", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Vỡ nặng góc đầu bên lái: đèn pha vỡ nát, tai xe dập, capo cong vênh, cản trước nứt vỡ. Chi phí gara công bố ~20.000.000đ, sửa 5 ngày — ước tính gara, chưa có hóa đơn.", 20_000_000, None, "ref-34-cx5-vo-dau", 5),
    ("REF_35", "Garage Quang Đức (ước tính)", "Kia Seltos 2021", "Cửa xe + Hông xe", 2, "Mức 2: Móp vừa",
     "Móp hai cửa bên lái, trầy sơn sâu lộ lót, ốp hốc bánh + lazang sau hư. Chi phí gara công bố ~10.000.000đ, sửa 5 ngày — ước tính gara, chưa có hóa đơn.", 10_000_000, None, "ref-35-seltos-mop-cua", 5),
    ("REF_36", "Garage Quang Đức (ước tính)", "MG ZS", "Đầu xe + Nắp capo + Đèn pha", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Va chạm nặng phần đầu vỡ máy: rách cản trước, biến dạng tai xe + xương tăng cứng + sắt xi, capo + bản lề, rách giàn nóng/két nước, đèn pha hai bên, túi khí bung. Chi phí gara công bố ~gần 80.000.000đ, sửa 15 ngày (xe có bảo hiểm thân vỏ) — ước tính gara, chưa có hóa đơn.", 80_000_000, None, "ref-36-mg-zs-nat-dau", 5),
    ("REF_37", "Vietnam Star Hà Nội (hóa đơn hãng)", "Mercedes-Benz S400 2017", "Cánh cửa", 3, "Mức 3: Vỡ/Biến dạng nặng",
     "Xe máy tông gãy gập cửa trước bên lái, tapi cửa bung. Hóa đơn đại lý chính hãng Vietnam Star: thay cửa + tapi + khóa + gioăng 260.234.360đ gồm thuế — giá hãng xe sang, dùng chuẩn mức độ.", 260_234_360, None, "ref-37-s400-gay-cua", 2),
]

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

-- 20 nguon uy tin dung de tong hop bang gia
CREATE TABLE IF NOT EXISTS price_sources (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    name     TEXT NOT NULL,
    url      TEXT NOT NULL,
    used_for TEXT
);

-- 49 dong xe co trong bang gia that theo model (model-price-table.json v1.4)
CREATE TABLE IF NOT EXISTS vehicle_models (
    model_key TEXT PRIMARY KEY,
    label     TEXT NOT NULL
);

-- 139 o co gia cong khai: gia thay moi that cua bo phan tren dung dong xe.
-- Gia hang thuong CHUA gom VAT 10% va cong lap (xem cot includes/note).
CREATE TABLE IF NOT EXISTS model_part_prices (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    model_key   TEXT NOT NULL REFERENCES vehicle_models (model_key),
    model_label TEXT NOT NULL,
    part        TEXT NOT NULL,
    min_vnd     INTEGER NOT NULL CHECK (min_vnd > 0),
    max_vnd     INTEGER NOT NULL CHECK (max_vnd >= min_vnd),
    kind        TEXT NOT NULL,
    includes    TEXT,
    source      TEXT NOT NULL,
    note        TEXT,
    variant     TEXT
);

-- 278 o CHUA co gia cong khai: backend tra cuu thay o nay thi co bao gia theo VIN,
-- tuyet doi khong nhan gia xe khac sang.
CREATE TABLE IF NOT EXISTS model_part_prices_missing (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    model_key   TEXT NOT NULL REFERENCES vehicle_models (model_key),
    model_label TEXT NOT NULL,
    part        TEXT NOT NULL,
    reason      TEXT NOT NULL
);

-- 62 nguon cua bang gia theo model (truy vet tung con so ve nguon + ngay)
CREATE TABLE IF NOT EXISTS model_price_sources (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    name     TEXT NOT NULL,
    url      TEXT NOT NULL,
    used_for TEXT
);

-- Cong/son thuc te theo bang gia (moi khoa trong paintLabor = 1 dong; nhom co phan khuc tach theo <key>.<segment>)
CREATE TABLE IF NOT EXISTS model_paint_labor (
    item_key TEXT PRIMARY KEY,
    min_vnd  INTEGER NOT NULL CHECK (min_vnd > 0),
    max_vnd  INTEGER NOT NULL CHECK (max_vnd >= min_vnd),
    source   TEXT NOT NULL
);

-- 33 muc gia: 12 bo phan x 3 muc do (son dam / go son / thay moi)
-- Gia xe pho thong, KHONG phan biet hang/model xe. Chua gom VAT.
CREATE TABLE IF NOT EXISTS price_items (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    part           TEXT NOT NULL,
    severity       INTEGER NOT NULL CHECK (severity IN (1, 2, 3)),
    severity_label TEXT NOT NULL,
    action         TEXT NOT NULL,
    min_vnd        INTEGER NOT NULL CHECK (min_vnd > 0),
    max_vnd        INTEGER NOT NULL CHECK (max_vnd > min_vnd),
    confidence     TEXT NOT NULL CHECK (confidence IN ('cao', 'trung bình')),
    note           TEXT
);

-- 4 moc kiem tra tong chi phi ca vu
CREATE TABLE IF NOT EXISTS case_level_anchors (
    id      INTEGER PRIMARY KEY AUTOINCREMENT,
    label   TEXT NOT NULL,
    min_vnd INTEGER NOT NULL,
    max_vnd INTEGER NOT NULL,
    source  TEXT NOT NULL
);

-- 14 case thuc te MoMo. compensation_vnd = TONG tien ca vu (gan cho vung
-- hu hai chinh), KHONG phai bang gia theo mon.
CREATE TABLE IF NOT EXISTS reference_cases (
    ref_id           TEXT PRIMARY KEY,
    insurer          TEXT NOT NULL,
    vehicle          TEXT NOT NULL,
    part             TEXT NOT NULL,
    severity         INTEGER NOT NULL CHECK (severity IN (1, 2, 3)),
    severity_label   TEXT NOT NULL,
    description      TEXT NOT NULL,
    compensation_vnd INTEGER NOT NULL,
    premium_vnd      INTEGER  -- phi bao hiem / nam, NULL neu khong ro
);

-- 42 anh mau: 3 anh/case (goc khac nhau, cung gia). ref_id = REF_xx / REF_xxb / REF_xxc
CREATE TABLE IF NOT EXISTS reference_photos (
    ref_id   TEXT PRIMARY KEY,
    case_ref TEXT NOT NULL REFERENCES reference_cases (ref_id),
    file_name TEXT NOT NULL,
    angle_no INTEGER NOT NULL CHECK (angle_no IN (1, 2, 3, 4, 5, 6, 7))
);
"""


def main():
    with open(os.path.join(ROOT, "src/main/resources/price-table.json"), encoding="utf-8") as fh:
        table = json.load(fh)

    if os.path.exists(DB_PATH):
        os.remove(DB_PATH)
    con = sqlite3.connect(DB_PATH)
    cur = con.cursor()
    cur.executescript(SCHEMA)

    cur.execute("INSERT INTO meta (key, value) VALUES (?, ?)", ("version", table["version"]))
    cur.execute("INSERT INTO meta (key, value) VALUES (?, ?)", ("updated", table["updated"]))
    cur.execute("INSERT INTO meta (key, value) VALUES (?, ?)", ("currency", table["currency"]))
    cur.execute("INSERT INTO meta (key, value) VALUES (?, ?)", ("scope", table["scope"]))

    for s in table["sources"]:
        cur.execute("INSERT INTO price_sources (name, url, used_for) VALUES (?, ?, ?)",
                    (s["name"], s["url"], s["usedFor"]))
    for it in table["items"]:
        cur.execute(
            "INSERT INTO price_items (part, severity, severity_label, action, min_vnd, max_vnd, confidence, note)"
            " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            (it["part"], it["severity"], it["severityLabel"], it["action"],
             it["minVnd"], it["maxVnd"], it["confidence"], it.get("note")))
    for a in table["caseLevelAnchors"]:
        cur.execute("INSERT INTO case_level_anchors (label, min_vnd, max_vnd, source) VALUES (?, ?, ?, ?)",
                    (a["label"], a["minVnd"], a["maxVnd"], a["source"]))

    with open(os.path.join(ROOT, "src/main/resources/model-price-table.json"), encoding="utf-8") as fh:
        model_table = json.load(fh)

    cur.execute("INSERT INTO meta (key, value) VALUES (?, ?)",
                ("model_price_table_version", model_table["version"]))
    cur.execute("INSERT INTO meta (key, value) VALUES (?, ?)",
                ("model_price_table_updated", model_table["updated"]))

    model_labels = {}
    for m in model_table["models"]:
        model_labels[m["key"]] = m["label"]
        cur.execute("INSERT INTO vehicle_models (model_key, label) VALUES (?, ?)",
                    (m["key"], m["label"]))
    for p in model_table["prices"]:
        cur.execute(
            "INSERT INTO model_part_prices (model_key, model_label, part, min_vnd, max_vnd,"
            " kind, includes, source, note, variant) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (p["model"], model_labels[p["model"]], p["part"], p["minVnd"], p["maxVnd"],
             p["kind"], p.get("includes"), p["source"], p.get("note"), p.get("variant")))
    for cell in model_table["missingPrices"]:
        model_key, part = cell.split(":", 1)
        cur.execute(
            "INSERT INTO model_part_prices_missing (model_key, model_label, part, reason)"
            " VALUES (?, ?, ?, ?)",
            (model_key, model_labels[model_key], part,
             "không có giá công khai — báo giá theo VIN"))
    for s in model_table["sources"]:
        cur.execute("INSERT INTO model_price_sources (name, url, used_for) VALUES (?, ?, ?)",
                    (s["name"], s["url"], s["usedFor"]))
    paint_labor_rows = []
    for item_key, v in model_table["paintLabor"].items():
        if v is None:
            continue
        if "minVnd" in v:
            paint_labor_rows.append((item_key, v["minVnd"], v["maxVnd"], v["source"]))
        else:
            for seg, sv in v.items():
                if sv is not None:
                    paint_labor_rows.append((f"{item_key}.{seg}", sv["minVnd"], sv["maxVnd"], sv["source"]))
    for item_key, min_vnd, max_vnd, source in paint_labor_rows:
        cur.execute("INSERT INTO model_paint_labor (item_key, min_vnd, max_vnd, source)"
                    " VALUES (?, ?, ?, ?)",
                    (item_key, min_vnd, max_vnd, source))

    for c in CASES:
        ref, insurer, vehicle, part, sev, sev_label, desc, comp, prem, slug = c[:10]
        n_photos = c[10] if len(c) > 10 else 3  # mac dinh 3 anh/case (MoMo)
        cur.execute(
            "INSERT INTO reference_cases (ref_id, insurer, vehicle, part, severity, severity_label,"
            " description, compensation_vnd, premium_vnd) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (ref, insurer, vehicle, part, sev, sev_label, desc, comp, prem))
        for angle, suffix in ((1, ""), (2, "b"), (3, "c"), (4, "d"), (5, "e"), (6, "f"), (7, "g"))[:n_photos]:
            prefix = "ref-" + ref[4:]  # REF_05 -> ref-05
            fname = slug if not suffix else slug.replace(prefix, prefix + suffix, 1)
            cur.execute(
                "INSERT INTO reference_photos (ref_id, case_ref, file_name, angle_no) VALUES (?, ?, ?, ?)",
                (ref + suffix, ref, fname + ".jpg", angle))
    con.commit()

    # Xuat file .sql (schema + INSERT) de xem/sua bang tay
    with open(SQL_PATH, "w", encoding="utf-8") as out:
        out.write("-- SQLite luu thong tin gia - AI Motor Claim Assessor\n")
        out.write("-- Sinh tu: python3 db/build-price-db.py (nguon: price-table.json + model-price-table.json v1.4 + 33 case)\n")
        out.write("-- Dung: sqlite3 price-data.db < price-data.sql\n\n")
        for line in con.iterdump():
            out.write(line + "\n")

    # Kiem tra
    checks = {
        "price_sources": 21, "price_items": 33, "case_level_anchors": 4,
        "reference_cases": 33, "reference_photos": 101,
        "vehicle_models": 49,
        "model_part_prices": 139,
        "model_part_prices_missing": 278,
        "model_price_sources": 73,
        "model_paint_labor": len(paint_labor_rows),
    }
    ok = True
    for tbl, expect in checks.items():
        got = cur.execute(f"SELECT COUNT(*) FROM {tbl}").fetchone()[0]
        print(f"{tbl}: {got} (mong doi {expect}) {'OK' if got == expect else 'SAI!'}")
        ok = ok and got == expect
    # Moi anh deu co file that trong storage/
    missing = []
    for (ref_id, fname) in cur.execute("SELECT ref_id, file_name FROM reference_photos"):
        if not os.path.exists(os.path.join(ROOT, "storage/reference-damages", fname)):
            missing.append((ref_id, fname))
    print("anh thieu file that:", missing if missing else "khong co")
    ok = ok and not missing
    con.close()
    print("OK" if ok else "CO LOI - kiem tra lai")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
