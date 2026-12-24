package net.kdt.pojavlaunch.modloaders.modpacks.models;

public class SearchResult {
    public int totalResultCount;
    /** false, если следующей страницы нет */
    public boolean hasMore = true;
    public ModItem[] results;
}
