package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.StreamSupport;

/**
 * Read-only view of one block of an ISS response: {@code {"columns": [...], "data": [[...], ...]}}.
 * Column lookup is case-insensitive because ISS uses upper case for market data and lower case for bondization.
 * Getters return {@code null} for absent values, including ISS placeholders like {@code "0000-00-00"}.
 */
public final class IssTable {
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Map<String, Integer> columnIndexes;
    private final List<Row> rows;

    private IssTable(Map<String, Integer> columnIndexes, List<JsonNode> data) {
        this.columnIndexes = columnIndexes;
        this.rows = data.stream().map(Row::new).toList();
    }

    /**
     * @return the block of the response, or an empty table if the response has no such block
     */
    public static IssTable of(JsonNode response, String blockName) {
        JsonNode block = response == null ? null : response.get(blockName);
        if (block == null || !block.path("columns").isArray() || !block.path("data").isArray()) {
            return new IssTable(Map.of(), List.of());
        }

        Map<String, Integer> columnIndexes = new HashMap<>();
        JsonNode columns = block.get("columns");
        for (int i = 0; i < columns.size(); i++) {
            columnIndexes.put(columns.get(i).asText().toUpperCase(Locale.ROOT), i);
        }

        List<JsonNode> data = StreamSupport.stream(block.get("data").spliterator(), false).toList();
        return new IssTable(columnIndexes, data);
    }

    public List<Row> rows() {
        return rows;
    }

    public Optional<Row> firstRow() {
        return rows.stream().findFirst();
    }

    /**
     * @return the first row, or a row without values if the table is empty
     */
    public Row firstRowOrEmpty() {
        return firstRow().orElseGet(this::emptyRow);
    }

    /**
     * @return a row without values: every getter returns {@code null}
     */
    public Row emptyRow() {
        return new Row(null);
    }

    public final class Row {
        private final JsonNode values;

        private Row(JsonNode values) {
            this.values = values;
        }

        private JsonNode value(String column) {
            Integer index = columnIndexes.get(column.toUpperCase(Locale.ROOT));
            if (values == null || index == null) {
                return null;
            }

            JsonNode value = values.get(index);
            return value == null || value.isNull() ? null : value;
        }

        public String string(String column) {
            JsonNode value = value(column);
            if (value == null) {
                return null;
            }

            String text = value.asText().trim();
            return text.isEmpty() ? null : text;
        }

        public BigDecimal decimal(String column) {
            JsonNode value = value(column);
            if (value == null) {
                return null;
            }

            if (value.isNumber()) {
                return value.decimalValue();
            }

            try {
                String text = value.asText().trim();
                return text.isEmpty() ? null : new BigDecimal(text);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        public Integer integer(String column) {
            BigDecimal value = decimal(column);
            return value == null ? null : value.intValue();
        }

        public LocalDate date(String column) {
            String text = string(column);
            if (text == null || text.startsWith("0000")) {
                return null;
            }

            try {
                return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
            } catch (DateTimeParseException e) {
                return null;
            }
        }

        public LocalDateTime dateTime(String column) {
            String text = string(column);
            if (text == null || text.startsWith("0000")) {
                return null;
            }

            try {
                return LocalDateTime.parse(text, DATE_TIME);
            } catch (DateTimeParseException e) {
                return null;
            }
        }

        public LocalTime time(String column) {
            String text = string(column);
            if (text == null) {
                return null;
            }

            try {
                return LocalTime.parse(text);
            } catch (DateTimeParseException e) {
                return null;
            }
        }
    }
}
