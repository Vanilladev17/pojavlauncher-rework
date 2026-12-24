package net.kdt.pojavlaunch.modloaders.modpacks.models;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Разбор versionId профиля и сопоставление его с версиями Modrinth. */
public final class ModVersionUtils {
    private static final Pattern VERSION = Pattern.compile("\\d+\\.\\d+(?:\\.\\d+)?");

    private ModVersionUtils() {}

    /** Fabric/Forge/NeoForge: Quilt считаем совместимым с Fabric. */
    public static String detectLoader(String versionId) {
        if (versionId == null) return null;
        String id = versionId.toLowerCase(Locale.ROOT);
        if (id.contains("neoforge")) return "neoforge";
        if (id.contains("fabric") || id.contains("quilt")) return "fabric";
        if (id.contains("forge")) return "forge";
        return null;
    }

    /** Извлекает номер Minecraft из обычных id Fabric, Quilt, Forge и NeoForge. */
    public static String extractMcVersion(String versionId) {
        if (versionId == null) return null;
        String value = versionId.trim();
        if (value.isEmpty()) return null;
        String[] rawTokens = value.split("[-_\\s]+");
        List<String> candidates = new ArrayList<>();
        for (String rawToken : rawTokens) {
            Matcher matcher = VERSION.matcher(rawToken);
            if (matcher.find()) candidates.add(matcher.group());
        }
        if (candidates.isEmpty()) return null;
        // Minecraft releases use the 1.x/1.x.y form. Loader versions can also
        // look like 0.16.9 or 52.0.2, so do not simply take the last number.
        for (String candidate : candidates) {
            if (candidate.startsWith("1.")) return candidate;
        }
        return candidates.get(0);
    }

    public static boolean sameVersion(String first, String second) {
        if (first == null || second == null) return false;
        return first.trim().equalsIgnoreCase(second.trim());
    }
}
