package net.kdt.pojavlaunch.modloaders.modpacks.api;

import android.util.Log;

import androidx.annotation.NonNull;

import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.modloaders.modpacks.api.modloader.LoaderInstaller;
import net.kdt.pojavlaunch.modloaders.modpacks.models.Constants;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModDetail;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModItem;
import net.kdt.pojavlaunch.modloaders.modpacks.models.SearchFilters;
import net.kdt.pojavlaunch.modloaders.modpacks.models.SearchResult;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Group all apis under the same umbrella, as another layer of abstraction
 */
public class CommonApi implements ModpackApi {

    private final ModpackApi mCurseforgeApi;
    private final ModpackApi mModrinthApi;
    private final ModpackApi[] mModpackApis;

    public static final byte PACK_MODRINTH = 1;
    public static final byte PACK_CURSEFORGE = 2;
    public static final byte PACK_UNDEFINED = 0;

    public CommonApi(String curseforgeApiKey) {
        mModrinthApi = new ModrinthApi();
        if ("DUMMY".equals(curseforgeApiKey)) {
            mCurseforgeApi = null;
            mModpackApis = new ModpackApi[]{mModrinthApi};
        } else {
            mCurseforgeApi = new CurseforgeApi(curseforgeApiKey);
            mModpackApis = new ModpackApi[]{mModrinthApi, mCurseforgeApi};
        }
    }

    @Override
    public SearchResult searchMod(SearchFilters searchFilters, SearchResult previousPageResult) {
        CommonApiSearchResult previousCommon = previousPageResult instanceof CommonApiSearchResult
                ? (CommonApiSearchResult) previousPageResult : null;
        SearchResult[] oldResults = previousCommon != null && previousCommon.searchResults != null
                ? previousCommon.searchResults : new SearchResult[0];
        SearchResult[] results = new SearchResult[mModpackApis.length];
        SearchResult[] pageResults = new SearchResult[mModpackApis.length];
        for (int i = 0; i < results.length; i++) {
            results[i] = i < oldResults.length ? oldResults[i] : null;
        }

        Future<?>[] futures = new Future<?>[mModpackApis.length];
        boolean hasPendingRequest = false;
        for (int i = 0; i < mModpackApis.length; i++) {
            SearchResult previousSource = results[i];
            if (previousCommon != null) {
                if (previousSource == null || !previousSource.hasMore) continue;
            }
            futures[i] = PojavApplication.sExecutorService.submit(new ApiDownloadTask(i, searchFilters,
                    previousSource));
            hasPendingRequest = true;
        }

        if (Thread.interrupted()) {
            cancelAllFutures(futures);
            return null;
        }
        boolean anySuccessful = false;
        for (int i = 0; i < mModpackApis.length; i++) {
            Future<?> future = futures[i];
            if (future == null) continue;
            try {
                SearchResult pageResult = (SearchResult) future.get();
                pageResults[i] = pageResult;
                if (pageResult == null) {
                    results[i] = null;
                } else {
                    results[i] = pageResult;
                    anySuccessful = true;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                cancelAllFutures(futures);
                return null;
            } catch (Exception e) {
                // Keep successful results from the other endpoints.
                e.printStackTrace();
                results[i] = null;
            }
        }
        if (hasPendingRequest && !anySuccessful) return null;

        int totalSize = 0;
        boolean hasMore = false;
        ArrayList<ModItem[]> filteredResults = new ArrayList<>(results.length);
        for (int i = 0; i < results.length; i++) {
            SearchResult result = results[i];
            if (result != null) totalSize += result.totalResultCount;
            // Fuse only this page, never the previous page of an exhausted endpoint.
            SearchResult pageResult = pageResults[i];
            if (pageResult == null) continue;
            hasMore |= pageResult.hasMore;
            ModItem[] searchResults = pageResult.results;
            if (searchResults == null || searchResults.length == 0) continue;
            filteredResults.add(searchResults);
        }
        filteredResults.trimToSize();
        if (Thread.interrupted()) return null;

        ModItem[] concatenatedItems = buildFusedResponse(filteredResults);
        if (Thread.interrupted()) return null;
        CommonApiSearchResult commonApiSearchResult = previousCommon;
        if (commonApiSearchResult == null) commonApiSearchResult = new CommonApiSearchResult();
        commonApiSearchResult.searchResults = results;
        commonApiSearchResult.totalResultCount = totalSize;
        commonApiSearchResult.results = concatenatedItems;
        commonApiSearchResult.hasMore = hasMore;
        return commonApiSearchResult;
    }

    @Override
    public ModDetail getModDetails(ModItem item) {
        Log.i("CommonApi", "Invoking getModDetails on item.apiSource="+item.apiSource +" item.title="+item.title);
        return getModpackApi(item.apiSource).getModDetails(item);
    }

    @Override
    public LoaderInstaller installModpack(ModDetail modDetail, int selectedVersion) throws IOException {
        return getModpackApi(modDetail.apiSource).installModpack(modDetail, selectedVersion);
    }

    public LoaderInstaller installLocalModpack(String modpackName, File modpackFile, String icon) throws IOException {
        short s = checkModpack(modpackFile);
        switch (s) {
            case PACK_MODRINTH:
                return mModrinthApi.installLocalModpack(modpackName, modpackFile, icon);
            case PACK_CURSEFORGE:
                if (mCurseforgeApi == null) return null;
                else return mCurseforgeApi.installLocalModpack(modpackName, modpackFile, icon);
            case PACK_UNDEFINED:
                modpackFile.delete();
                return null;
            default:
                return null;
        }
    }

    private @NonNull ModpackApi getModpackApi(int apiSource) {
        switch (apiSource) {
            case Constants.SOURCE_MODRINTH:
                return mModrinthApi;
            case Constants.SOURCE_CURSEFORGE:
                if (mCurseforgeApi == null) return null;
                else return mCurseforgeApi;
            default:
                throw new UnsupportedOperationException("Unknown API source: " + apiSource);
        }
    }

    public static short checkModpack(File outFile) {
        try (ZipFile zipFile = new ZipFile(outFile)) {
            ZipEntry modrinth = zipFile.getEntry("modrinth.index.json");
            ZipEntry curseforge = zipFile.getEntry("manifest.json");
            if (modrinth != null) {
                return CommonApi.PACK_MODRINTH;
            }
            if (curseforge != null) {
                return CommonApi.PACK_CURSEFORGE;
            }
            return CommonApi.PACK_UNDEFINED; // return this if no modpack was detected
        } catch (Exception e) {
            return -1;
        }
    }

    /** Fuse the arrays in a way that's fair for every endpoint */
    private ModItem[] buildFusedResponse(List<ModItem[]> modMatrix){
        int totalSize = 0;

        // Calculate the total size of the merged array
        for (ModItem[] array : modMatrix) {
            totalSize += array.length;
        }

        ModItem[] fusedItems = new ModItem[totalSize];

        int mergedIndex = 0;
        int maxLength = 0;

        // Find the maximum length of arrays
        for (ModItem[] array : modMatrix) {
            if (array.length > maxLength) {
                maxLength = array.length;
            }
        }

        // Populate the merged array
        for (int i = 0; i < maxLength; i++) {
            for (ModItem[] matrix : modMatrix) {
                if (i < matrix.length) {
                    fusedItems[mergedIndex] = matrix[i];
                    mergedIndex++;
                }
            }
        }

        return fusedItems;
    }

    private void cancelAllFutures(Future<?>[] futures) {
        for(Future<?> future : futures) {
            if(future == null) continue;
            future.cancel(true);
        }
    }

    private class ApiDownloadTask implements Callable<SearchResult> {
        private final int mModApi;
        private final SearchFilters mSearchFilters;
        private final SearchResult mPreviousPageResult;

        private ApiDownloadTask(int modApi, SearchFilters searchFilters, SearchResult previousPageResult) {
            this.mModApi = modApi;
            this.mSearchFilters = searchFilters;
            this.mPreviousPageResult = previousPageResult;
        }

        @Override
        public SearchResult call() {
            return mModpackApis[mModApi].searchMod(mSearchFilters, mPreviousPageResult);
        }
    }

    class CommonApiSearchResult extends SearchResult {
        SearchResult[] searchResults = new SearchResult[mModpackApis.length];
    }
}
