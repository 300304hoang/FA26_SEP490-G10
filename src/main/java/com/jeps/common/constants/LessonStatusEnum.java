package com.jeps.common.constants;

import java.util.Locale;

/**
 * Publication state of a lesson. The database enforces a CHECK constraint that only allows
 * {@code ACTIVE} and {@code INACTIVE} (see {@code lessons_status_check}).
 */
public enum LessonStatusEnum {

    ACTIVE("Hiển thị"),
    INACTIVE("Đang ẩn");

    private final String label;

    LessonStatusEnum(String label) {
        this.label = label;
    }

    public String getValue() {
        return name();
    }

    public String getLabel() {
        return label;
    }

    public boolean isVisible() {
        return this == ACTIVE;
    }

    /** Unknown or blank values fall back to {@link #ACTIVE} because the column is NOT NULL. */
    public static LessonStatusEnum fromParam(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return ACTIVE;
        }
        String normalized = rawValue.trim().toUpperCase(Locale.ROOT);
        for (LessonStatusEnum status : values()) {
            if (status.name().equals(normalized)) {
                return status;
            }
        }
        return ACTIVE;
    }

}
