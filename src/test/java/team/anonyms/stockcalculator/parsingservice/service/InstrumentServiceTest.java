package team.anonyms.stockcalculator.parsingservice.service;

import org.junit.jupiter.api.Test;
import team.anonyms.stockcalculator.parsingservice.dto.instrument.InstrumentDto;
import team.anonyms.stockcalculator.parsingservice.exception.InstrumentNotFoundException;
import team.anonyms.stockcalculator.parsingservice.exception.InvalidInputException;
import team.anonyms.stockcalculator.parsingservice.service.moex.MoexBondParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstrumentServiceTest {
    private final Map<String, InstrumentDto> snapshotted = new HashMap<>();
    private final Map<String, MoexBondParser.IssSecurity> bondsOnMoex = new HashMap<>();
    private final List<String> codesAskedOnMoex = new ArrayList<>();

    private final ParsingService parsingService = new ParsingService(null, null, null, null, null) {
        @Override
        public MoexBondParser.IssSecurity findBond(String code) {
            codesAskedOnMoex.add(code);

            MoexBondParser.IssSecurity security = bondsOnMoex.get(code);
            if (security == null) {
                throw new InstrumentNotFoundException("Instrument with ISIN " + code + " is not found on MOEX");
            }

            return security;
        }
    };

    private final InstrumentService instrumentService = new InstrumentService(parsingService, null) {
        @Override
        Optional<InstrumentDto> findSnapshotted(String code) {
            return Optional.ofNullable(snapshotted.get(code));
        }
    };

    @Test
    void wrongIsinIsRejectedWithoutAskingMoex() {
        InvalidInputException e = assertThrows(
                InvalidInputException.class,
                () -> instrumentService.findBond("RU000A10DQA9")
        );

        assertTrue(e.getMessage().startsWith("Check digit of the ISIN does not match"), e.getMessage());
        assertEquals(InstrumentService.ENTER_ISIN, e.getProbableSolution());
        assertThrows(InvalidInputException.class, () -> instrumentService.findBond(" "));
        assertEquals(List.of(), codesAskedOnMoex);
    }

    @Test
    void bondWithSnapshotIsAnsweredWithoutAskingMoex() {
        InstrumentDto bond = new InstrumentDto("RU000A1038V6", "SU26238RMFS4", "ОФЗ 26238", "ОФЗ-ПД 26238");
        snapshotted.put("SU26238RMFS4", bond);

        assertEquals(bond, instrumentService.findBond(" su26238rmfs4 "));
        assertEquals(List.of(), codesAskedOnMoex);
    }

    @Test
    void otherBondIsFoundOnMoex() {
        bondsOnMoex.put("RU000A10DQA8", new MoexBondParser.IssSecurity(
                "RU000A10DQA8", "RU000A10DQA8", "ОФЗ 33 CNY", "ОФЗ 33 в юанях", "stock_bonds", "TQOY", true
        ));

        assertEquals(
                new InstrumentDto("RU000A10DQA8", "RU000A10DQA8", "ОФЗ 33 CNY", "ОФЗ 33 в юанях"),
                instrumentService.findBond("ru000a10dqa8")
        );
        assertEquals(List.of("RU000A10DQA8"), codesAskedOnMoex);
    }

    @Test
    void validIsinMoexDoesNotHaveIsNotFound() {
        InstrumentNotFoundException e = assertThrows(
                InstrumentNotFoundException.class,
                () -> instrumentService.findBond("RU000A1038V6")
        );

        assertEquals("Instrument with ISIN RU000A1038V6 is not found on MOEX", e.getMessage());
    }
}
