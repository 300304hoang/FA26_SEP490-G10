package com.jeps.modules.course.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jeps.modules.course.dto.CourseVersionDiff;
import com.jeps.modules.course.dto.CourseVersionDiff.LessonPair;
import com.jeps.modules.course.dto.CourseVersionDiff.LessonContentDiff;
import com.jeps.modules.course.dto.CourseVersionDiff.LessonContentDiff.Group;
import com.jeps.modules.course.dto.CourseVersionDiff.LessonContentDiff.Item;
import com.jeps.modules.course.dto.CourseVersionDiff.TextChange;
import com.jeps.modules.course.repository.CourseUpgradeRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * So sánh từng phần nội dung của một bài học giữa hai phiên bản cho học viên xem.
 * Đáp án đúng, giải thích và câu hỏi của bài thi không được hiện, chỉ báo là đã đổi.
 */
@Service
public class LessonContentDiffService {

    private static final String GENERAL = "Thông tin bài học";
    private static final String AUDIO = "File nghe";
    private static final Pattern HTML_TAG = Pattern.compile("<\\s*/?\\s*[a-zA-Z][^>]*>");
    private static final Pattern HTML_BREAK = Pattern.compile("(?i)<\\s*(br|/p|/li|/div|/h[1-6]|/tr)\\b[^>]*>");

    private static final Pattern MARKDOWN = Pattern.compile("(?m)^#{1,6}\\s+|\\*\\*|^```.*$");

    /** Một mục nội dung ở một phiên bản. @param hidden nội dung chỉ dùng để biết có đổi hay không */
    private record Entry(String title, Map<String, String> fields, String hidden) {}

    private final CourseUpgradeRepository upgrades;
    private final ObjectMapper json;

    public LessonContentDiffService(CourseUpgradeRepository upgrades, ObjectMapper json) {
        this.upgrades = upgrades;
        this.json = json;
    }

    /**
     * So sánh hai phiên bản. Lưu lại một bài có thể ghi dữ liệu theo cách khác dù nội dung vẫn vậy,
     * nên bài bị báo đổi nội dung được đọc lại và chỉ giữ khi nội dung thật sự khác.
     */
    public CourseVersionDiff compareVersions(long fromVersionId, long toVersionId) {
        CourseVersionDiff diff = upgrades.compare(fromVersionId, toVersionId);
        List<Long> ids = diff.pairs().stream().filter(pair -> pair.changes().contains(CourseUpgradeRepository.BODY))
                .flatMap(pair -> Stream.of(pair.oldId(), pair.newId())).toList();
        if (ids.isEmpty()) return diff;
        Map<Long, Map<String, Object>> rows = upgrades.findLessonBodies(ids);
        List<LessonPair> pairs = diff.pairs().stream().map(pair -> {
            if (!pair.changes().contains(CourseUpgradeRepository.BODY)
                    || !body(rows.get(pair.oldId())).equals(body(rows.get(pair.newId())))) return pair;
            return new LessonPair(pair.before(), pair.after(),
                    pair.changes().stream().filter(change -> !change.equals(CourseUpgradeRepository.BODY)).toList());
        }).toList();
        return new CourseVersionDiff(pairs, diff.infoChanges());
    }

    /** Nội dung đầy đủ của bài, giữ cả định dạng và thứ tự; không phụ thuộc vào cách dữ liệu được ghi. */
    private List<Object> body(Map<String, Object> row) {
        JsonNode payload = parse(row.get("payload"));
        Map<String, List<Entry>> lists = lists(row, payload);
        // Khi lưu bài nghe, file nghe của bài được lấy từ câu hỏi đầu tiên.
        String audio = first(raw(row.get("audio_url")), raw(payload.path("questions").path(0).path("questionAudioUrl").asText("")));
        String passage = first(raw(payload.path("passage").asText("")), raw(row.get("body")));
        String content = generated(lists) || raw(row.get("content")).equals(passage) ? "" : raw(row.get("content"));
        return List.of(raw(row.get("lesson_type")), raw(row.get("description")), audio, passage, content,
                lists, list(payload, "questions", "questionText", this::lessonQuestion));
    }

    private static String raw(Object value) {
        return HtmlUtils.htmlUnescape(Objects.toString(value, "").replace("\r\n", "\n")).strip();
    }

    /** @param oldId null nếu là bài mới; @param newId null nếu bài bị bỏ */
    public LessonContentDiff compare(Long oldId, Long newId) {
        Map<String, List<Entry>> before = read(oldId);
        Map<String, List<Entry>> after = read(newId);
        List<String> labels = new ArrayList<>(after.keySet());
        before.keySet().stream().filter(label -> !labels.contains(label)).forEach(labels::add);
        List<Group> groups = new ArrayList<>();
        for (String label : labels) {
            Group group = compare(label, before.getOrDefault(label, List.of()), after.getOrDefault(label, List.of()));
            if (!group.items().isEmpty()) groups.add(group);
        }
        String note = null;
        if (upgrades.isExamLesson(newId != null ? newId : oldId)) note = "Câu hỏi của bài thi không được hiện trước khi bạn làm bài.";
        else if (groups.isEmpty()) note = "Chỉ thay đổi cách trình bày hoặc thứ tự, nội dung giữ nguyên.";
        return new LessonContentDiff(groups, note);
    }

    // ---- So sánh ----

    /** Ghép mục cùng tên trước; mục còn lại ở cùng vị trí được coi là mục đã sửa tên. */
    private static Group compare(String label, List<Entry> before, List<Entry> after) {
        Map<String, List<Integer>> byTitle = new HashMap<>();
        for (int i = 0; i < before.size(); i++) byTitle.computeIfAbsent(before.get(i).title(), key -> new ArrayList<>()).add(i);
        Integer[] match = new Integer[after.size()];
        boolean[] used = new boolean[before.size()];
        for (int i = 0; i < match.length; i++) {
            List<Integer> same = byTitle.get(after.get(i).title());
            if (same == null || same.isEmpty()) continue;
            match[i] = same.remove(0);
            used[match[i]] = true;
        }
        for (int i = 0; i < match.length && i < used.length; i++) {
            if (match[i] == null && !used[i]) {
                match[i] = i;
                used[i] = true;
            }
        }
        List<Item> items = new ArrayList<>();
        int same = 0;
        for (int i = 0; i < match.length; i++) {
            Item item = match[i] == null ? whole("ADDED", after.get(i)) : changed(before.get(match[i]), after.get(i));
            if (item == null) same++;
            else items.add(item);
        }
        for (int i = 0; i < used.length; i++) {
            if (!used[i]) items.add(whole("REMOVED", before.get(i)));
        }
        return new Group(label, items, same);
    }

    private static Item whole(String state, Entry entry) {
        List<TextChange> fields = new ArrayList<>();
        entry.fields().forEach((label, value) -> {
            if (!value.isEmpty()) fields.add(new TextChange(label, value, value, label.equals(AUDIO)));
        });
        return new Item(state, entry.title(), fields, null);
    }

    private static Item changed(Entry before, Entry after) {
        List<TextChange> fields = new ArrayList<>();
        List<String> labels = new ArrayList<>(after.fields().keySet());
        before.fields().keySet().stream().filter(label -> !labels.contains(label)).forEach(labels::add);
        for (String label : labels) {
            String old = before.fields().getOrDefault(label, "");
            String now = after.fields().getOrDefault(label, "");
            if (!old.equals(now)) fields.add(new TextChange(label, old, now, label.equals(AUDIO)));
        }
        String note = before.hidden().equals(after.hidden()) ? null : "Đáp án hoặc phần giải thích đã được cập nhật.";
        return fields.isEmpty() && note == null ? null : new Item("CHANGED", after.title(), fields, note);
    }

    // ---- Đọc nội dung ----

    private Map<String, List<Entry>> read(Long lessonId) {
        Map<String, List<Entry>> groups = new LinkedHashMap<>();
        if (lessonId == null) return groups;
        Map<String, Object> row = upgrades.findLessonContent(lessonId);
        JsonNode payload = parse(row.get("payload"));
        String body = first(plain(payload.path("passage").asText("")), plain(row.get("body")));
        Map<String, List<Entry>> lists = lists(row, payload);
        String content = generated(lists) ? "" : MARKDOWN.matcher(plain(row.get("content"))).replaceAll("").strip();

        Map<String, String> general = new LinkedHashMap<>();
        general.put("Tên bài", plain(row.get("title")));
        general.put("Chương", plain(row.get("section_name")));
        general.put("Thời lượng", unit(row.get("duration_minutes"), " phút"));
        general.put("Học thử", Boolean.TRUE.equals(row.get("preview")) ? "Có" : "Không");
        general.put("Mô tả", plain(row.get("description")));
        general.put("Nội dung", content.equals(body) ? "" : content);
        general.put("Bài đọc", body);
        general.put(AUDIO, plain(row.get("audio_url")));
        general.put("Bài luyện tập", plain(row.get("quiz_title")));
        general.put("Điểm đạt của bài luyện tập", plain(row.get("quiz_score")));
        general.put("Tên bộ flashcard", plain(row.get("deck_name")));
        general.put("Cấp độ bộ flashcard", plain(row.get("deck_level")));
        general.put("Đề thi", plain(row.get("exam_title")));
        general.put("Thời gian làm bài", unit(row.get("exam_minutes"), " phút"));
        general.put("Điểm đạt của đề thi", plain(row.get("exam_score")));
        general.put("Số câu của đề thi", plain(row.get("exam_questions")));
        groups.put(GENERAL, List.of(new Entry(GENERAL, general, "")));

        groups.putAll(lists);
        groups.put("Câu hỏi trong bài", list(payload, "questions", "questionText", this::lessonQuestion));
        groups.put("Câu hỏi luyện tập", upgrades.findQuizQuestions(lessonId).stream().map(this::quizQuestion).toList());
        groups.put("Flashcard", upgrades.findOfficialCards(lessonId).stream().map(this::card).toList());
        return groups;
    }

    private Map<String, List<Entry>> lists(Map<String, Object> row, JsonNode payload) {
        Map<String, List<Entry>> lists = new LinkedHashMap<>();
        switch (plain(row.get("skill_type")).toUpperCase(java.util.Locale.ROOT)) {
            case "VOCABULARY" -> lists.put("Từ vựng", list(payload, "words", "word", this::word));
            case "KANJI" -> lists.put("Chữ Hán", list(payload, "kanjis", "character", this::kanji));
            case "GRAMMAR" -> lists.put("Mẫu ngữ pháp", list(payload, "grammars", "pattern", this::grammar));
            default -> { }
        }
        return lists;
    }

    /** Các bài này có phần nội dung được tạo tự động từ chính danh sách từ, chữ, mẫu nên không so sánh lại. */
    private static boolean generated(Map<String, List<Entry>> lists) {
        return lists.values().stream().anyMatch(entries -> !entries.isEmpty());
    }

    /** Danh sách trong payload; bài cũ chỉ có một mục thì các trường nằm ngay ở gốc. */
    private static List<Entry> list(JsonNode payload, String field, String key, java.util.function.Function<JsonNode, Entry> reader) {
        List<Entry> entries = new ArrayList<>();
        if (payload.path(field).isArray() && !payload.path(field).isEmpty()) payload.path(field).forEach(node -> entries.add(reader.apply(node)));
        else if (!text(payload, key).isEmpty()) entries.add(reader.apply(payload));
        return entries;
    }

    private Entry word(JsonNode node) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Từ", text(node, "word"));
        fields.put("Cách đọc", text(node, "wordReading", "reading"));
        fields.put("Hán Việt", text(node, "hanviet"));
        fields.put("Từ loại", text(node, "partOfSpeech"));
        fields.put("Nghĩa", text(node, "wordMeaning", "meaning"));
        fields.put("Ví dụ", first(examples(node), join("\n", text(node, "wordExample", "example"), text(node, "wordExampleVi", "exampleVi"))));
        return new Entry(fields.get("Từ"), fields, "");
    }

    private Entry kanji(JsonNode node) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Chữ Hán", text(node, "character"));
        fields.put("Hán Việt", text(node, "hanviet"));
        fields.put("Nghĩa", text(node, "kanjiMeaning"));
        fields.put("Âm On", text(node, "onReading"));
        fields.put("Âm Kun", text(node, "kunReading"));
        fields.put("Số nét", text(node, "strokeCount"));
        fields.put("Bộ thủ", text(node, "radical"));
        List<String> compounds = new ArrayList<>();
        node.path("compounds").forEach(c -> compounds.add(join(" · ", text(c, "compoundWord"), text(c, "compoundReading"), text(c, "compoundMeaning"))));
        fields.put("Từ ghép", join("\n", compounds.toArray(String[]::new)));
        return new Entry(fields.get("Chữ Hán"), fields, "");
    }

    private Entry grammar(JsonNode node) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Mẫu", text(node, "pattern"));
        fields.put("Ý nghĩa", text(node, "meaning"));
        fields.put("Cấu trúc", text(node, "formation"));
        fields.put("Cách dùng", text(node, "description"));
        fields.put("Ví dụ", examples(node));
        return new Entry(fields.get("Mẫu"), fields, "");
    }

    private Entry lessonQuestion(JsonNode node) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Câu hỏi", text(node, "questionText"));
        List<String> options = new ArrayList<>();
        for (String key : List.of("A", "B", "C", "D")) {
            String option = text(node, "option" + key);
            if (!option.isEmpty()) options.add(key + ". " + option);
        }
        fields.put("Lựa chọn", String.join("\n", options));
        fields.put(AUDIO, text(node, "questionAudioUrl"));
        return new Entry(fields.get("Câu hỏi"), fields, text(node, "correct") + "|" + text(node, "explanation"));
    }

    private Entry quizQuestion(Map<String, Object> row) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Đoạn văn", plain(row.get("passage")));
        fields.put("Câu hỏi", plain(row.get("content")));
        List<String> options = new ArrayList<>();
        parse(row.get("options")).forEach(option -> options.add(text(option, "key") + ". " + text(option, "text")));
        fields.put("Lựa chọn", String.join("\n", options));
        fields.put(AUDIO, plain(row.get("audio_url")));
        return new Entry(fields.get("Câu hỏi"), fields, row.get("answer_key") + "|" + plain(row.get("explanation")));
    }

    private Entry card(Map<String, Object> row) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Từ", plain(row.get("vocabulary")));
        fields.put("Cách đọc", plain(row.get("reading")));
        fields.put("Nghĩa", plain(row.get("meaning")));
        fields.put("Ví dụ", plain(row.get("example_sentence")));
        return new Entry(fields.get("Từ"), fields, "");
    }

    private static String examples(JsonNode node) {
        List<String> examples = new ArrayList<>();
        node.path("examples").forEach(e -> examples.add(join("\n", text(e, "jp", "exampleJp"), text(e, "vi", "exampleVi"))));
        return join("\n", examples.toArray(String[]::new));
    }

    private JsonNode parse(Object value) {
        try {
            JsonNode node = value == null ? json.createObjectNode() : json.readTree(value.toString());
            return node.isTextual() ? json.readTree(node.asText()) : node;
        } catch (JsonProcessingException exception) {
            return json.createObjectNode();
        }
    }

    /** Giá trị đầu tiên có nội dung trong các tên trường. */
    private static String text(JsonNode node, String... names) {
        for (String name : names) {
            String value = plain(node.path(name).asText(""));
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    /** Văn bản thuần: nội dung soạn bằng HTML được bỏ thẻ nhưng giữ xuống dòng. */
    private static String plain(Object value) {
        String text = Objects.toString(value, "").replace("\r\n", "\n");
        if (HTML_TAG.matcher(text).find()) {
            text = HtmlUtils.htmlUnescape(HTML_TAG.matcher(HTML_BREAK.matcher(text).replaceAll("\n")).replaceAll(""));
        }
        return text.strip();
    }

    private static String unit(Object value, String unit) {
        return value == null ? "" : value + unit;
    }

    private static String first(String value, String fallback) {
        return value.isEmpty() ? fallback : value;
    }

    private static String join(String separator, String... parts) {
        return String.join(separator, java.util.Arrays.stream(parts).filter(part -> !part.isEmpty()).toList());
    }
}
