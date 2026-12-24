package net.kdt.pojavlaunch.modloaders.modpacks.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.kdt.mcgui.ProgressLayout;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.downloader.Downloader;
import net.kdt.pojavlaunch.downloader.TaskMetadata;
import net.kdt.pojavlaunch.mirrors.DownloadMirror;
import net.kdt.pojavlaunch.modloaders.FabriclikeUtils;
import net.kdt.pojavlaunch.modloaders.ForgelikeUtils;
import net.kdt.pojavlaunch.modloaders.Lwjgl3ifyUtils;
import net.kdt.pojavlaunch.modloaders.modpacks.api.modloader.FabriclikeLoaderInstaller;
import net.kdt.pojavlaunch.modloaders.modpacks.api.modloader.ForgelikeLoaderInstaller;
import net.kdt.pojavlaunch.modloaders.modpacks.api.modloader.LoaderInstaller;
import net.kdt.pojavlaunch.modloaders.modpacks.api.modloader.Lwjgl3ifyLoaderInstaller;
import net.kdt.pojavlaunch.modloaders.modpacks.models.Constants;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModDetail;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModItem;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModVersionUtils;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModrinthIndex;
import net.kdt.pojavlaunch.modloaders.modpacks.models.SearchFilters;
import net.kdt.pojavlaunch.modloaders.modpacks.models.SearchResult;
import net.kdt.pojavlaunch.utils.FileUtils;
import net.kdt.pojavlaunch.utils.ZipUtils;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.zip.ZipFile;

public class ModrinthApi implements ModpackApi{
    private final ApiHandler mApiHandler;
    public ModrinthApi(){
        mApiHandler = new ApiHandler("https://api.modrinth.com/v2");
    }

    @Override
    public SearchResult searchMod(SearchFilters searchFilters, SearchResult previousPageResult) {
        ModrinthSearchResult modrinthSearchResult = previousPageResult instanceof ModrinthSearchResult
                ? (ModrinthSearchResult) previousPageResult : null;

        // Fixes an issue where the offset being equal or greater than total_hits is ignored
        if (modrinthSearchResult != null && modrinthSearchResult.previousOffset >= modrinthSearchResult.totalResultCount) {
            ModrinthSearchResult emptyResult = new ModrinthSearchResult();
            emptyResult.results = new ModItem[0];
            emptyResult.totalResultCount = modrinthSearchResult.totalResultCount;
            emptyResult.previousOffset = modrinthSearchResult.previousOffset;
            emptyResult.hasMore = false;
            return emptyResult;
        }


        // Build the facets filters
        HashMap<String, Object> params = new HashMap<>();
        StringBuilder facetString = new StringBuilder();
        facetString.append("[");
        facetString.append(String.format("[\"project_type:%s\"]", searchFilters.isModpack ? "modpack" : "mod"));
        if(searchFilters.hasMcVersion())
            facetString.append(String.format(",[\"versions:%s\"]", searchFilters.mcVersion));
        // Моды фильтруем по загрузчику: у модпаков своя категория (fabric/forge/...),
        // у модов Modrinth хранит загрузчик именно в categories
        if(!searchFilters.isModpack && searchFilters.hasModLoader()) {
            String loader = searchFilters.modLoader.toLowerCase(Locale.ROOT);
            if ("fabric".equals(loader)) {
                // Inner facet values are OR-ed; Quilt is the Fabric-compatible catalogue entry.
                facetString.append(",[\"categories:fabric\",\"categories:quilt\"]");
            } else {
                facetString.append(String.format(",[\"categories:%s\"]", loader));
            }
        }
        facetString.append("]");
        params.put("facets", facetString.toString());
        params.put("query", searchFilters.name);
        params.put("limit", 50);
        params.put("index", "relevance");
        if(modrinthSearchResult != null)
            params.put("offset", modrinthSearchResult.previousOffset);

        JsonObject response = mApiHandler.get("search", params, JsonObject.class);
        if(response == null) return null;
        JsonArray responseHits = response.getAsJsonArray("hits");
        if(responseHits == null) return null;

        ModItem[] items = new ModItem[responseHits.size()];
        for(int i=0; i<responseHits.size(); ++i){
            JsonObject hit = responseHits.get(i).getAsJsonObject();
            items[i] = new ModItem(
                    Constants.SOURCE_MODRINTH,
                    hit.get("project_type").getAsString().equals("modpack"),
                    hit.get("project_id").getAsString(),
                    hit.get("title").getAsString(),
                    hit.get("description").getAsString(),
                    hit.get("icon_url").getAsString()
            );
        }
        if(modrinthSearchResult == null) modrinthSearchResult = new ModrinthSearchResult();
        modrinthSearchResult.previousOffset += responseHits.size();
        modrinthSearchResult.results = items;
        modrinthSearchResult.totalResultCount = response.get("total_hits").getAsInt();
        modrinthSearchResult.hasMore = responseHits.size() > 0
                && modrinthSearchResult.previousOffset < modrinthSearchResult.totalResultCount;
        return modrinthSearchResult;
    }

    /** Загрузчик текущего поиска: в каталоге модов показываем только подходящие версии. */
    private static String getRequestedLoader(SearchFilters filters) {
        if (filters == null || filters.isModpack || !filters.hasModLoader()) return null;
        return filters.modLoader.toLowerCase(Locale.ROOT);
    }

    private static String getRequestedMcVersion(SearchFilters filters) {
        return filters == null || !filters.hasMcVersion() ? null : filters.mcVersion;
    }

    /** Оставлен для совместимости с ModpackApi#getModDetails(ModItem). */
    @Override
    public ModDetail getModDetails(ModItem item) {
        return getModDetails(item, null);
    }

    /** Загружает все страницы версий и оставляет только совместимые релизы. */
    public ModDetail getModDetails(ModItem item, SearchFilters filters) {
        return getModDetailsInternal(item, getRequestedLoader(filters), getRequestedMcVersion(filters));
    }

    private ModDetail getModDetailsInternal(ModItem item, String loader, String mcVersion) {
        if (item == null || item.id == null || item.id.isEmpty()) return null;
        JsonArray response = getAllVersions(item.id);
        if (response == null) return null;

        ArrayList<String> namesList = new ArrayList<>();
        ArrayList<String> mcNamesList = new ArrayList<>();
        ArrayList<String[]> mcVariantsList = new ArrayList<>();
        ArrayList<String> urlsList = new ArrayList<>();
        ArrayList<String> fileNamesList = new ArrayList<>();
        ArrayList<String> hashesList = new ArrayList<>();

        for (int i = 0; i < response.size(); i++) {
            JsonElement versionElement = response.get(i);
            if (versionElement == null || !versionElement.isJsonObject()) continue;
            JsonObject version = versionElement.getAsJsonObject();
            String[] variants = readGameVersions(version);
            if (loader != null && !hasLoader(version, loader)) continue;
            if (mcVersion != null && !containsVersion(variants, mcVersion)) continue;

            JsonObject file = selectDownloadFile(version);
            if (file == null) continue;
            JsonElement nameElement = version.get("name");
            if (nameElement == null || nameElement.isJsonNull()) continue;

            namesList.add(nameElement.getAsString());
            mcNamesList.add(variants.length > 0 ? variants[0] : "");
            mcVariantsList.add(variants);
            urlsList.add(file.get("url").getAsString());
            JsonElement fileNameElement = file.get("filename");
            fileNamesList.add(fileNameElement == null || fileNameElement.isJsonNull()
                    ? "" : fileNameElement.getAsString());

            JsonElement hashesElement = file.get("hashes");
            JsonObject hashesMap = hashesElement != null && hashesElement.isJsonObject()
                    ? hashesElement.getAsJsonObject() : null;
            JsonElement sha1 = hashesMap == null ? null : hashesMap.get("sha1");
            hashesList.add(sha1 == null || sha1.isJsonNull() ? null : sha1.getAsString());
        }

        String[] names = namesList.toArray(new String[0]);
        String[] mcNames = mcNamesList.toArray(new String[0]);
        String[] urls = urlsList.toArray(new String[0]);
        String[] hashes = hashesList.toArray(new String[0]);
        String[][] mcVariants = mcVariantsList.toArray(new String[0][]);
        ModDetail detail = new ModDetail(item, names, mcNames, urls, hashes, mcVariants);
        detail.versionFileNames = fileNamesList.toArray(new String[0]);
        return detail;
    }

    /** The versions endpoint is paginated; one request can omit older releases. */
    private JsonArray getAllVersions(String projectId) {
        final int pageSize = 100;
        JsonArray allVersions = new JsonArray();
        int offset = 0;
        while (true) {
            HashMap<String, Object> params = new HashMap<>();
            params.put("limit", pageSize);
            params.put("offset", offset);
            JsonArray page = mApiHandler.get(String.format("project/%s/version", projectId),
                    params, JsonArray.class);
            if (page == null) return null;
            for (int i = 0; i < page.size(); i++) allVersions.add(page.get(i));
            if (page.size() < pageSize) break;
            offset += page.size();
        }
        return allVersions;
    }

    private static String[] readGameVersions(JsonObject version) {
        JsonElement element = version.get("game_versions");
        if (element == null || !element.isJsonArray()) return new String[0];
        JsonArray array = element.getAsJsonArray();
        String[] result = new String[array.size()];
        for (int i = 0; i < result.length; i++) {
            JsonElement value = array.get(i);
            result[i] = value == null || value.isJsonNull() ? "" : value.getAsString();
        }
        return result;
    }

    private static boolean hasLoader(JsonObject version, String requestedLoader) {
        JsonElement element = version.get("loaders");
        if (element == null || !element.isJsonArray()) return false;
        JsonArray loaders = element.getAsJsonArray();
        for (int i = 0; i < loaders.size(); i++) {
            JsonElement loaderElement = loaders.get(i);
            if (loaderElement == null || loaderElement.isJsonNull()) continue;
            String name = loaderElement.getAsString().toLowerCase(Locale.ROOT);
            if (name.equals(requestedLoader)
                    || ("fabric".equals(requestedLoader) && "quilt".equals(name))) return true;
        }
        return false;
    }

    private static boolean containsVersion(String[] versions, String requested) {
        for (String version : versions) {
            if (ModVersionUtils.sameVersion(version, requested)) return true;
        }
        return false;
    }

    /** Prefer the primary file, but use another file if it has a usable URL. */
    private static JsonObject selectDownloadFile(JsonObject version) {
        JsonElement element = version.get("files");
        if (element == null || !element.isJsonArray()) return null;
        JsonArray files = element.getAsJsonArray();
        JsonObject fallback = null;
        for (int i = 0; i < files.size(); i++) {
            JsonElement fileElement = files.get(i);
            if (fileElement == null || !fileElement.isJsonObject()) continue;
            JsonObject file = fileElement.getAsJsonObject();
            if (!hasDownloadUrl(file)) continue;
            if (fallback == null) fallback = file;
            JsonElement primary = file.get("primary");
            if (primary != null && !primary.isJsonNull() && primary.getAsBoolean()) return file;
        }
        return fallback;
    }

    private static boolean hasDownloadUrl(JsonObject file) {
        JsonElement url = file.get("url");
        return url != null && url.isJsonPrimitive() && !url.getAsString().isEmpty();
    }

    @Override
    public LoaderInstaller installModpack(ModDetail modDetail, int selectedVersion) throws IOException{
        //TODO considering only modpacks for now
        return ModpackInstaller.downloadModpack(modDetail, selectedVersion, this::installMrpack);
    }

    public LoaderInstaller installLocalModpack(String modpackName, File modpackFile, String icon) throws IOException {
        return ModpackInstaller.installModpack(modpackName, modpackName, modpackFile, icon, this::installMrpack);
    }

    private static LoaderInstaller createInfo(ModrinthIndex modrinthIndex, File installDestination) throws IOException {
        if(modrinthIndex == null) return null;
        Map<String, String> dependencies = modrinthIndex.dependencies;
        String mcVersion = dependencies.get("minecraft");
        if(mcVersion == null) return null;
        String modLoaderVersion;
        if((modLoaderVersion = dependencies.get("forge")) != null) {
            return new ForgelikeLoaderInstaller(ForgelikeUtils.FORGE_UTILS, mcVersion, modLoaderVersion);
        } else if((modLoaderVersion = dependencies.get("fabric-loader")) != null) {
            return new FabriclikeLoaderInstaller(FabriclikeUtils.FABRIC_UTILS, mcVersion, modLoaderVersion);
        } else if((modLoaderVersion = dependencies.get("quilt-loader")) != null) {
            return new FabriclikeLoaderInstaller(FabriclikeUtils.QUILT_UTILS, mcVersion, modLoaderVersion);
        } else if((modLoaderVersion = dependencies.get("neoforge")) != null) {
            return new ForgelikeLoaderInstaller(ForgelikeUtils.NEOFORGE_UTILS, mcVersion, modLoaderVersion);
        } else if(dependencies.size() == 1) {
            // "Vanilla" pack. Possibly GT:NH, let's try to detect lwjgl3ify
            File lwjgl3ifyJar = Lwjgl3ifyUtils.detectLwjgl3ifyJar(installDestination);
            if(lwjgl3ifyJar != null) return new Lwjgl3ifyLoaderInstaller(lwjgl3ifyJar);
        }

        return null;
    }

    private LoaderInstaller installMrpack(File mrpackFile, File instanceDestination) throws IOException {
        try (ZipFile modpackZipFile = new ZipFile(mrpackFile)){
            ModrinthIndex modrinthIndex = Tools.GLOBAL_GSON.fromJson(
                    Tools.read(ZipUtils.getEntryStream(modpackZipFile, "modrinth.index.json")),
                    ModrinthIndex.class);
            try {
                new ModrinthDownloader().startDownloads(modrinthIndex.files, instanceDestination);
            }catch (InterruptedException e) {
                throw new IOException("NIY: InterruptedException", e);
            }
            ProgressLayout.setProgress(ProgressLayout.INSTALL_MODPACK, 0, R.string.modpack_download_applying_overrides, 1, 2);
            ZipUtils.zipExtract(modpackZipFile, "overrides/", instanceDestination);
            ProgressLayout.setProgress(ProgressLayout.INSTALL_MODPACK, 50, R.string.modpack_download_applying_overrides, 2, 2);
            ZipUtils.zipExtract(modpackZipFile, "client-overrides/", instanceDestination);
            return createInfo(modrinthIndex, instanceDestination);
        }
    }

    class ModrinthSearchResult extends SearchResult {
        int previousOffset;
    }

    static class ModrinthDownloader extends Downloader {
        public ModrinthDownloader() {
            super(ProgressLayout.INSTALL_MODPACK);
        }

        protected void startDownloads(ModrinthIndex.ModrinthIndexFile[] indexFiles, File instanceDestination) throws IOException, InterruptedException {
            String absoluteInstancePath = instanceDestination.getAbsolutePath();
            ArrayList<TaskMetadata> taskMetadatas = new ArrayList<>(indexFiles.length);
            for(ModrinthIndex.ModrinthIndexFile file : indexFiles) {
                File targetPath = new File(instanceDestination, file.path);
                if(!targetPath.getAbsolutePath().startsWith(absoluteInstancePath)) throw new IOException("Bad path!");
                FileUtils.ensureParentDirectory(targetPath);
                taskMetadatas.add(new TaskMetadata(
                        targetPath, new URL(file.downloads[0]), // TODO source selection
                        file.fileSize, file.hashes.sha1,
                        DownloadMirror.DOWNLOAD_CLASS_NONE
                ));
            }
            runDownloads(taskMetadatas);
        }
    }
}
