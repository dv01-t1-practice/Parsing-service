package team.anonyms.stockcalculator.parsingservice.service.moex;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

class IssTableTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void readsNumbersAndDatesByColumnNameRegardlessOfOrderAndCase() throws JsonProcessingException {
        var table = table("""
                {"columns":["value","PRICE","Tradedate","time","lots","code"],
                 "data":[[" 12.3500 ",102.5,"2026-02-28 15:04:05","15:04:05",4,"  BOND  "],
                         ["0",0,"2026-03-01"]]}
                """);

        assertEquals(2, table.rows().size());
        var first = table.firstRow().orElseThrow();
        assertEquals(new BigDecimal("12.3500"), first.decimal("VALUE"));
        assertEquals(new BigDecimal("102.5"), first.decimal("price"));
        assertEquals(4, first.integer("LOTS"));
        assertEquals("BOND", first.string("Code"));
        assertEquals(LocalDateTime.of(2026, 2, 28, 15, 4, 5), first.dateTime("TRADEDATE"));
        assertEquals(LocalDate.of(2026, 2, 28), first.date("tradedate"));
        assertEquals(LocalTime.of(15, 4, 5), first.time("Time"));

        var second = table.rows().get(1);
        assertEquals(LocalDate.of(2026, 3, 1), second.date("tradeDate"));
        assertEquals(BigDecimal.ZERO, second.decimal("value"));
        assertNull(second.integer("lots"));
        assertNull(second.string("missing"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"columns\":{},\"data\":[]}", "{\"columns\":[],\"data\":null}"})
    void malformedBlocksHaveNoRows(String block) throws JsonProcessingException {
        IssTable table = table(block);

        assertTrue(table.rows().isEmpty());
        assertTrue(table.firstRow().isEmpty());
        assertNull(table.firstRowOrEmpty().decimal("price"));
    }

    @Test
    void missingResponseAndMissingBlockAreEmpty() {
        assertTrue(IssTable.of(null, "prices").rows().isEmpty());
        assertTrue(IssTable.of(MAPPER.createObjectNode(), "prices").rows().isEmpty());
    }

    @Test
    void ignoresMissingInvalidAndPlaceholderValuesWithoutLosingValidCells() throws JsonProcessingException {
        var row = table("""
                {"columns":["blank","bad","absent","placeholder","date","value"],
                 "data":[["  ","invalid",null,"0000-00-00 00:00:00","2026-02-30",7]]}
                """).firstRowOrEmpty();

        assertNull(row.string("blank"));
        assertNull(row.decimal("blank"));
        assertNull(row.decimal("bad"));
        assertNull(row.integer("absent"));
        assertNull(row.date("date"));
        assertNull(row.time("bad"));
        assertNull(row.time("absent"));
        assertNull(row.dateTime("bad"));
        assertNull(row.dateTime("absent"));
        assertNull(row.dateTime("placeholder"));
        assertNull(row.date("placeholder"));
        assertNull(row.date("absent"));
        assertEquals(7, row.integer("value"));
    }

    private static IssTable table(String block) throws JsonProcessingException {
        return IssTable.of(MAPPER.readTree("{\"prices\":" + block + "}"), "prices");
    }
}
