package com.biyelunwen.iaas.cloud;

import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;

@Slf4j
public final class PaginationGuard {

    private static final ThreadLocal<Boolean> LAST_TRUNCATED = new ThreadLocal<>();

    public record PaginatedResult<T>(List<T> items, int pagesFetched, boolean truncated) {
    }

    public record PageSlice<T>(List<T> items, String explicitNextMarker, Boolean hasMore) {
        public static <T> PageSlice<T> of(List<T> items) {
            return new PageSlice<>(items, null, null);
        }

        public static <T> PageSlice<T> of(List<T> items, String explicitNextMarker, Boolean hasMore) {
            return new PageSlice<>(items, explicitNextMarker, hasMore);
        }
    }

    private PaginationGuard() {
    }

    public static void clearLastTruncated() {
        LAST_TRUNCATED.remove();
    }

    public static void markLastTruncated(boolean truncated) {
        LAST_TRUNCATED.set(truncated);
    }

    public static boolean consumeLastTruncated() {
        Boolean flag = LAST_TRUNCATED.get();
        LAST_TRUNCATED.remove();
        return Boolean.TRUE.equals(flag);
    }

    public static <T> PaginatedResult<T> paginateByMarker(int maxPages,
                                                         int pageSize,
                                                         Function<String, List<T>> pageFetcher,
                                                         Function<T, String> idExtractor) {
        return paginateWithSlices(
                maxPages,
                pageSize,
                marker -> PageSlice.of(pageFetcher.apply(marker)),
                idExtractor
        );
    }

    public static <T> PaginatedResult<T> paginateWithSlices(int maxPages,
                                                            int pageSize,
                                                            Function<String, PageSlice<T>> sliceFetcher,
                                                            Function<T, String> fallbackIdExtractor) {
        int safeMaxPages = Math.max(1, maxPages);
        int safePageSize = Math.max(1, pageSize);
        List<T> collected = new ArrayList<>();
        Set<String> seenMarkers = new HashSet<>();
        String marker = null;
        int pagesFetched = 0;
        boolean truncated = false;

        LAST_TRUNCATED.remove();
        for (int page = 1; page <= safeMaxPages; page++) {
            PageSlice<T> slice = sliceFetcher.apply(marker);
            pagesFetched = page;
            List<T> items = slice != null && slice.items() != null ? slice.items() : List.of();
            if (items.isEmpty()) {
                break;
            }
            collected.addAll(items);

            Boolean explicitHasMore = slice != null ? slice.hasMore() : null;
            if (explicitHasMore != null) {
                if (!explicitHasMore) {
                    break;
                }
            } else if (items.size() < safePageSize) {
                break;
            }

            String nextMarker = slice != null ? slice.explicitNextMarker() : null;
            if (!StringUtils.hasText(nextMarker) && fallbackIdExtractor != null) {
                nextMarker = fallbackIdExtractor.apply(items.get(items.size() - 1));
            }
            if (!StringUtils.hasText(nextMarker)) {
                break;
            }
            if (!seenMarkers.add(nextMarker)) {
                log.warn("Pagination detected repeated marker '{}' at page {}; breaking cycle to prevent loop",
                        nextMarker, page);
                break;
            }
            if (page == safeMaxPages) {
                log.warn("Pagination hit circuit-breaker maxPages={} (collected={}); truncating remaining pages",
                        safeMaxPages, collected.size());
                truncated = true;
                break;
            }
            marker = nextMarker;
        }
        LAST_TRUNCATED.set(truncated);
        return new PaginatedResult<>(collected, pagesFetched, truncated);
    }

    public static <T> PaginatedResult<T> paginateByOffset(int maxPages,
                                                         int pageSize,
                                                         int initialOffset,
                                                         IntFunction<List<T>> pageFetcher) {
        int safeMaxPages = Math.max(1, maxPages);
        int safePageSize = Math.max(1, pageSize);
        List<T> collected = new ArrayList<>();
        int offset = initialOffset;
        int pagesFetched = 0;
        boolean truncated = false;

        LAST_TRUNCATED.remove();
        for (int page = 1; page <= safeMaxPages; page++) {
            List<T> items = pageFetcher.apply(offset);
            pagesFetched = page;
            if (items == null || items.isEmpty()) {
                break;
            }
            collected.addAll(items);
            if (items.size() < safePageSize) {
                break;
            }
            if (page == safeMaxPages) {
                log.warn("Offset pagination hit circuit-breaker maxPages={} (collected={}); truncating remaining pages",
                        safeMaxPages, collected.size());
                truncated = true;
                break;
            }
            offset += safePageSize;
        }
        LAST_TRUNCATED.set(truncated);
        return new PaginatedResult<>(collected, pagesFetched, truncated);
    }
}
