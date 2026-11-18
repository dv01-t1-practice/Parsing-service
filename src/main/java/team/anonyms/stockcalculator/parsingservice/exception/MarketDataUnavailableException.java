package team.anonyms.stockcalculator.parsingservice.exception;

/**
 * MOEX is unreachable or has not published data required for a snapshot (price, exchange rate, ...)
 */
public class MarketDataUnavailableException extends ParsingException {
    public MarketDataUnavailableException(String message) {
        super(message);
    }

    public MarketDataUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
