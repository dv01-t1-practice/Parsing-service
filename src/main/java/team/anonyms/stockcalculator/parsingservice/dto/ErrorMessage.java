package team.anonyms.stockcalculator.parsingservice.dto;

public record ErrorMessage(
        String errorMessage,
        String probableSolution
) {
}
