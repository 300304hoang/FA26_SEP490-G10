package com.jeps.common.util;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;

public final class PageLinks {

    private PageLinks() {
    }

    public static int clamp(int page, int size, long total) {
        return (int) Math.min(Math.max(0, page), Math.max(0, total - 1) / size);
    }

    public static <T> Page<T> slice(List<T> items, int page, int size) {
        var request = PageRequest.of(clamp(page, size, items.size()), size);
        int start = (int) request.getOffset();
        return new PageImpl<>(items.subList(start, Math.min(start + size, items.size())), request, items.size());
    }

    /** List URL keeping the non-blank filters, for fragments/components/pagination to append page=. */
    public static String of(String path, String... filterNameValuePairs) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath(path);
        for (int i = 0; i + 1 < filterNameValuePairs.length; i += 2) {
            String value = filterNameValuePairs[i + 1];
            if (value != null && !value.isBlank()) builder.queryParam(filterNameValuePairs[i], value);
        }
        return builder.encode().build().toUriString();
    }
}
