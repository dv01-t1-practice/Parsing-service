package team.anonyms.stockcalculator.parsingservice.exception;

/**
 * Expected failure of parsing an instrument. Its message is sent back to the risk service.
 */
public class ParsingException extends RuntimeException {
    public ParsingException(String message) {
        super(message);
    }

    public ParsingException(String message, Throwable cause) {
        super(message, cause);
    }
}
