package net.kdt.pojavlaunch.modloaders.modpacks.models;

import androidx.annotation.NonNull;

import java.util.Arrays;

public class ModDetail extends ModItem {
    public String[] versionNames;
    public String[] mcVersionNames;
    /** Все game_versions каждого релиза. */
    public String[][] mcVersionVariants;
    public String[] versionUrls;
    /** Original filename of the selected download file, when supplied by the API. */
    public String[] versionFileNames;
    /** SHA-1 хеша, null если хеш недоступен. */
    public String[] versionHashes;

    public ModDetail(ModItem item, String[] versionNames, String[] mcVersionNames,
                     String[] versionUrls, String[] hashes) {
        this(item, versionNames, mcVersionNames, versionUrls, hashes, null);
    }

    public ModDetail(ModItem item, String[] versionNames, String[] mcVersionNames,
                     String[] versionUrls, String[] hashes, String[][] mcVersionVariants) {
        super(item.apiSource, item.isModpack, item.id, item.title, item.description, item.imageUrl);
        this.versionNames = versionNames;
        this.mcVersionNames = mcVersionNames;
        this.versionUrls = versionUrls;
        this.versionHashes = hashes;
        this.mcVersionVariants = mcVersionVariants;
        for (int i = 0; i < versionNames.length; i++) {
            String mcVersion = mcVersionNames != null && i < mcVersionNames.length
                    ? mcVersionNames[i] : null;
            if (mcVersion != null && !mcVersion.isEmpty() && !versionNames[i].contains(mcVersion))
                versionNames[i] += " - " + mcVersion;
        }
    }

    /** Index of a release for the requested Minecraft version, or -1 if there is no exact match. */
    public int findVersionIndex(String mcVersion) {
        if (mcVersion == null || mcVersion.trim().isEmpty() || versionNames == null) return -1;
        for (int i = 0; i < versionNames.length; i++) {
            if (mcVersionVariants != null && i < mcVersionVariants.length
                    && mcVersionVariants[i] != null) {
                for (String variant : mcVersionVariants[i]) {
                    if (ModVersionUtils.sameVersion(variant, mcVersion)) return i;
                }
            } else if (mcVersionNames != null && i < mcVersionNames.length
                    && ModVersionUtils.sameVersion(mcVersionNames[i], mcVersion)) {
                return i;
            }
        }
        return -1;
    }

    @NonNull
    @Override
    public String toString() {
        return "ModDetail{" +
                "versionNames=" + Arrays.toString(versionNames) +
                ", mcVersionNames=" + Arrays.toString(mcVersionNames) +
                ", versionIds=" + Arrays.toString(versionUrls) +
                ", id='" + id + '\'' +
                ", title='" + title + '\'' +
                ", description='" + description + '\'' +
                ", imageUrl='" + imageUrl + '\'' +
                ", apiSource=" + apiSource +
                ", isModpack=" + isModpack +
                '}';
    }
}
