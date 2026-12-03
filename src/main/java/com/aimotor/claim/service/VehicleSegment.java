package com.aimotor.claim.service;

import com.aimotor.claim.model.CustomerVehicle;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * Phan khuc xe de chon bang gia: XE SANG (ap bang gia xe sang rieng) hay
 * PHO_THONG (bang gia mac dinh). Xac dinh theo HANG xe da dang ky - danh sach
 * hang xe sang pho bien tai VN. Hang khong nam trong danh sach = pho thong.
 * Muon them/bot hang: sua danh sach LUXURY_BRANDS roi khoi dong lai app.
 */
public final class VehicleSegment {

    public static final String LUXURY = "XE_SANG";
    public static final String MAINSTREAM = "PHO_THONG";

    /** Hang xe sang (da bo dau, chu thuong, tach tu) - so theo cum tu trong ten hang. */
    private static final List<String> LUXURY_BRANDS = List.of(
            "mercedes", "bmw", "audi", "lexus", "porsche",
            "land rover", "range rover", "jaguar", "volvo", "maserati",
            "bentley", "rolls royce", "ferrari", "lamborghini", "cadillac",
            "genesis", "tesla", "mini", "aston martin", "mclaren");

    private VehicleSegment() {
    }

    public static boolean isLuxury(CustomerVehicle vehicle) {
        return vehicle != null && isLuxury(vehicle.getBrand(), vehicle.getModel());
    }

    public static boolean isLuxury(String brand, String model) {
        String b = normalize(brand == null ? "" : brand);
        if (b.isBlank()) return false;
        List<String> tokens = List.of(b.split(" "));
        for (String lux : LUXURY_BRANDS) {
            if (containsTokens(tokens, List.of(lux.split(" ")))) return true;
        }
        return false;
    }

    public static String label(boolean luxury) {
        return luxury ? LUXURY : MAINSTREAM;
    }

    public static boolean isLuxuryLabel(String label) {
        return LUXURY.equals(label);
    }

    private static boolean containsTokens(List<String> tokens, List<String> keyword) {
        if (keyword.isEmpty() || keyword.size() > tokens.size()) return false;
        for (int i = 0; i + keyword.size() <= tokens.size(); i++) {
            if (tokens.subList(i, i + keyword.size()).equals(keyword)) return true;
        }
        return false;
    }

    private static String normalize(String s) {
        String n = s.replace('đ', 'd').replace('Đ', 'd');
        n = Normalizer.normalize(n, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll(" +", " ").trim();
    }
}
