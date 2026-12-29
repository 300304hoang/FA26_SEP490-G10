package com.jeps.modules.course.dto;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Khác biệt giữa hai phiên bản của một khóa học: dùng để tự tóm tắt nội dung cập nhật khi xuất bản
 * và để học viên so sánh trước khi nâng cấp.
 *
 * @param pairs       bài học của hai phiên bản, theo thứ tự hiển thị
 * @param infoChanges các phần giới thiệu khóa học đã đổi
 */
public record CourseVersionDiff(List<LessonPair> pairs, List<TextChange> infoChanges) {

    private static final int MAX_SUMMARY = 500;

    /** Bài học ở một phiên bản. */
    public record Side(long id, String title, String section, boolean visible, Long examId, int position,
                       int minutes, int cards, int questions) {

        public String detail() {
            List<String> parts = new ArrayList<>();
            if (section != null && !section.isBlank()) parts.add(section);
            parts.add("bài thứ " + position);
            if (minutes > 0) parts.add(minutes + " phút");
            if (cards > 0) parts.add(cards + " thẻ");
            if (questions > 0) parts.add(questions + " câu hỏi");
            return String.join(" · ", parts);
        }
    }

    /** Một bài học ở hai phiên bản; phía không có là null. @param changes các phần nội dung đã đổi */
    public record LessonPair(Side before, Side after, List<String> changes) {

        public Long oldId() {
            return before == null ? null : before.id();
        }

        public Long newId() {
            return after == null ? null : after.id();
        }

        public boolean newVisible() {
            return after != null && after.visible();
        }

        public boolean sameExam() {
            return before != null && after != null && Objects.equals(before.examId(), after.examId());
        }

        public String title() {
            return (after != null ? after : before).title();
        }

        public boolean oldVisible() {
            return before != null && before.visible();
        }

        private boolean inBoth() {
            return oldVisible() && newVisible();
        }
    }

    /** Một nhóm bài học trong bảng so sánh. @param hasDetail có nội dung thay đổi để mở xem */
    public record Group(String label, List<LessonPair> lessons, boolean hasDetail) {}

    /** Một dòng số liệu trong bảng so sánh. */
    public record Total(String label, long before, long after) {}

    public List<Group> groups() {
        List<Group> groups = new ArrayList<>();
        groups.add(new Group("Bài mới", added(), true));
        groups.add(new Group("Bài được cập nhật", changed(), true));
        groups.add(new Group("Đề thi được thay", replacedExams(), true));
        groups.add(new Group("Bài đổi chương hoặc thứ tự", moved(), false));
        groups.add(new Group("Bài không còn trong phiên bản mới", removed(), true));
        groups.removeIf(group -> group.lessons().isEmpty());
        return groups;
    }

    public List<Total> totals() {
        return List.of(new Total("Số chương", sections(LessonPair::before), sections(LessonPair::after)),
                new Total("Số bài học", count(LessonPair::before), count(LessonPair::after)),
                new Total("Tổng thời lượng (phút)", sum(LessonPair::before, Side::minutes), sum(LessonPair::after, Side::minutes)),
                new Total("Số flashcard", sum(LessonPair::before, Side::cards), sum(LessonPair::after, Side::cards)),
                new Total("Số câu hỏi", sum(LessonPair::before, Side::questions), sum(LessonPair::after, Side::questions)));
    }

    public List<LessonPair> replacedExams() {
        return filter(p -> p.inBoth() && !p.sameExam());
    }

    /**
     * Bài còn ở cả hai phiên bản nhưng đổi chương hoặc bị chuyển chỗ. Các bài giữ nguyên thứ tự so với nhau
     * (dãy dài nhất) được coi là đứng yên, nên chèn thêm một bài không làm mọi bài phía sau bị tính là chuyển chỗ.
     */
    private List<LessonPair> moved() {
        List<LessonPair> both = filter(LessonPair::inBoth);
        int[] length = new int[both.size()];
        int[] previous = new int[both.size()];
        int end = -1;
        for (int i = 0; i < length.length; i++) {
            length[i] = 1;
            previous[i] = -1;
            for (int j = 0; j < i; j++) {
                if (both.get(j).before().position() < both.get(i).before().position() && length[j] >= length[i]) {
                    length[i] = length[j] + 1;
                    previous[i] = j;
                }
            }
            if (end < 0 || length[i] > length[end]) end = i;
        }
        Set<LessonPair> still = new HashSet<>();
        for (int i = end; i >= 0; i = previous[i]) still.add(both.get(i));
        return both.stream().filter(p -> !still.contains(p) || !Objects.equals(p.before().section(), p.after().section())).toList();
    }

    public boolean isEmpty() {
        return groups().isEmpty() && infoChanges.isEmpty();
    }

    /** Tóm tắt cho học viên; bớt dần số tên bài được nêu để vừa độ dài cột lưu. */
    public String summary() {
        String text = "";
        for (int names = 5; names >= 0; names--) {
            text = summary(names);
            if (text.length() <= MAX_SUMMARY) break;
        }
        return text;
    }

    private String summary(int names) {
        List<String> parts = new ArrayList<>();
        describe(parts, "Thêm", "bài", added(), names);
        describe(parts, "Cập nhật", "bài", changed(), names);
        describe(parts, "Thay", "đề thi", replacedExams(), names);
        describe(parts, "Bỏ", "bài", removed(), names);
        if (!moved().isEmpty()) parts.add("Sắp xếp lại chương và bài học.");
        if (!infoChanges.isEmpty()) parts.add("Cập nhật phần giới thiệu khóa học.");
        return String.join(" ", parts);
    }

    private static void describe(List<String> parts, String verb, String noun, List<LessonPair> lessons, int names) {
        if (lessons.isEmpty()) return;
        String text = verb + " " + lessons.size() + " " + noun;
        if (names > 0) {
            text += ": " + String.join(", ", lessons.stream().limit(names).map(LessonPair::title).toList());
            if (lessons.size() > names) text += " và " + (lessons.size() - names) + " " + noun + " khác";
        }
        parts.add(text + ".");
    }

    private List<LessonPair> added() {
        return filter(p -> p.newVisible() && !p.oldVisible());
    }

    private List<LessonPair> changed() {
        return filter(p -> p.inBoth() && p.sameExam() && !p.changes().isEmpty());
    }

    private List<LessonPair> removed() {
        return filter(p -> p.oldVisible() && !p.newVisible());
    }

    private List<LessonPair> filter(Predicate<LessonPair> condition) {
        return pairs.stream().filter(condition).toList();
    }

    private long sections(java.util.function.Function<LessonPair, Side> side) {
        return pairs.stream().map(side).filter(s -> s != null && s.visible() && s.section() != null && !s.section().isBlank())
                .map(Side::section).distinct().count();
    }

    private long count(java.util.function.Function<LessonPair, Side> side) {
        return pairs.stream().map(side).filter(s -> s != null && s.visible()).count();
    }

    private long sum(java.util.function.Function<LessonPair, Side> side, ToIntFunction<Side> value) {
        return pairs.stream().map(side).filter(s -> s != null && s.visible()).mapToInt(value).sum();
    }

    /** So sánh phiên bản học viên đang học với phiên bản đang bán, kèm tiến độ sau khi nâng cấp. */
    public record CourseUpgradePreview(int fromVersionNo, int toVersionNo, long toVersionId, CourseVersionDiff diff,
                                       int keptCompleted, int oldProgress, int newProgress, String blockedReason) {}

    /** Khác biệt chi tiết của một bài học giữa hai phiên bản. @param note điều học viên cần biết thêm; có thể null */
    public record LessonContentDiff(List<Group> groups, String note) {

        /** Một loại nội dung (từ vựng, câu hỏi, flashcard...). @param same số mục giữ nguyên */
        public record Group(String label, List<Item> items, int same) {

            public long count(String state) {
                return items.stream().filter(item -> item.state().equals(state)).count();
            }
        }

        /**
         * Một mục được thêm, bỏ hoặc sửa. Mục sửa chỉ gồm các trường đã đổi.
         *
         * @param state ADDED, REMOVED hoặc CHANGED
         * @param note  thay đổi không hiện nội dung, ví dụ đáp án đúng
         */
        public record Item(String state, String title, List<TextChange> fields, String note) {}
    }

    /** Một trường nội dung ở hai phiên bản; tính được đoạn nào khác nhau để tô nổi bật. */
    public record TextChange(String label, String before, String after, boolean audio) {

        /** Vượt quá mức này thì tô cả đoạn giữa thay vì dò từng từ. */
        private static final long MAX_CELLS = 4_000_000;
        /** Một từ chữ Latinh (gồm tiếng Việt) hoặc số, một ký tự tiếng Nhật, hoặc một ký tự khác. */
        private static final Pattern TOKEN = Pattern.compile("[\\p{IsLatin}\\p{M}\\p{Nd}]+|\\X", Pattern.DOTALL);

        public record Segment(String text, boolean changed) {}

        public TextChange(String label, String before, String after) {
            this(label, before, after, false);
        }

        public List<Segment> beforeSegments() {
            return segments(tokens(before), tokens(after));
        }

        public List<Segment> afterSegments() {
            return segments(tokens(after), tokens(before));
        }

        private static List<String> tokens(String text) {
            List<String> tokens = new ArrayList<>();
            Matcher matcher = TOKEN.matcher(text);
            while (matcher.find()) tokens.add(matcher.group());
            return tokens;
        }

        /** Chia "own" thành các đoạn giống và khác so với "other". */
        private static List<Segment> segments(List<String> own, List<String> other) {
            int start = 0;
            int ownEnd = own.size();
            int otherEnd = other.size();
            while (start < ownEnd && start < otherEnd && own.get(start).equals(other.get(start))) start++;
            while (ownEnd > start && otherEnd > start && own.get(ownEnd - 1).equals(other.get(otherEnd - 1))) {
                ownEnd--;
                otherEnd--;
            }
            boolean[] changed = new boolean[own.size()];
            markChanged(changed, own, other, start, ownEnd, otherEnd);
            // Khoảng trắng nằm giữa hai từ đã đổi thì tô liền, tránh vụn thành từng từ.
            for (int i = 1; i < changed.length - 1; i++) {
                if (own.get(i).isBlank() && changed[i - 1] && changed[i + 1]) changed[i] = true;
            }
            List<Segment> segments = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < changed.length; i++) {
                if (i > 0 && changed[i] != changed[i - 1]) {
                    segments.add(new Segment(text.toString(), changed[i - 1]));
                    text.setLength(0);
                }
                text.append(own.get(i));
            }
            if (!text.isEmpty()) segments.add(new Segment(text.toString(), changed[changed.length - 1]));
            return segments;
        }

        private static void markChanged(boolean[] changed, List<String> own, List<String> other, int start, int ownEnd, int otherEnd) {
            int rows = ownEnd - start;
            int columns = otherEnd - start;
            for (int i = start; i < ownEnd; i++) changed[i] = true;
            if ((long) rows * columns > MAX_CELLS) return;
            int[][] common = new int[rows + 1][columns + 1];
            for (int i = rows - 1; i >= 0; i--) {
                for (int j = columns - 1; j >= 0; j--) {
                    common[i][j] = own.get(start + i).equals(other.get(start + j)) ? common[i + 1][j + 1] + 1
                            : Math.max(common[i + 1][j], common[i][j + 1]);
                }
            }
            for (int i = 0, j = 0; i < rows && j < columns; ) {
                if (own.get(start + i).equals(other.get(start + j))) {
                    changed[start + i] = false;
                    i++;
                    j++;
                } else if (common[i + 1][j] >= common[i][j + 1]) {
                    i++;
                } else {
                    j++;
                }
            }
        }
    }
}
