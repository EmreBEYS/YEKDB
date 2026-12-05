package com.yekdb.storage.record;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * In-memory free-space map rebuilt from durable page contents.
 *
 * <p>The map is intentionally derivable rather than a new on-disk format so
 * older YEKDB data files remain readable. Deleted record payloads are counted
 * as reclaimable while their record headers keep physical slot IDs stable.</p>
 */
public final class FreeSpaceMap {
    private final List<PageSpaceInfo> pages;

    public FreeSpaceMap(List<PageSpaceInfo> pages) {
        this.pages = Collections.unmodifiableList(
                new ArrayList<>(pages).stream()
                        .sorted(Comparator.comparingInt(PageSpaceInfo::pageId))
                        .toList()
        );
    }

    public List<PageSpaceInfo> pages() {
        return pages;
    }

    public List<Integer> candidatePages(int requiredBytes) {
        if (requiredBytes < 0) {
            throw new IllegalArgumentException("Required bytes cannot be negative.");
        }
        return pages.stream()
                .filter(page -> page.reusableBytes() >= requiredBytes)
                .sorted(Comparator
                        .comparingInt(PageSpaceInfo::reusableBytes)
                        .thenComparingInt(PageSpaceInfo::pageId))
                .map(PageSpaceInfo::pageId)
                .toList();
    }

    public List<Integer> emptyPages() {
        return pages.stream()
                .filter(PageSpaceInfo::isLogicallyEmpty)
                .map(PageSpaceInfo::pageId)
                .toList();
    }
}
