package team.anonyms.stockcalculator.parsingservice.mapper;

import jakarta.enterprise.context.ApplicationScoped;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.CurrencyRateDto;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.CurrencySnapshotDto;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.InstrumentSnapshotDto;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails.BondCashFlowDto;
import team.anonyms.stockcalculator.parsingservice.dto.snapshot.instrumentdetails.BondDetailsDto;
import team.anonyms.stockcalculator.parsingservice.entity.CurrencySnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondCashFlow;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.BondSnapshot;
import team.anonyms.stockcalculator.parsingservice.entity.snapshot.InstrumentSnapshot;

import java.math.BigDecimal;
import java.util.Comparator;

@ApplicationScoped
public class SnapshotMapper {
    public InstrumentSnapshotDto bondSnapshotToDto(BondSnapshot bondSnapshot) {
        InstrumentSnapshot instrumentSnapshot = bondSnapshot.getInstrumentSnapshot();

        return new InstrumentSnapshotDto(
                instrumentSnapshot.getId(),
                instrumentSnapshot.getType(),
                instrumentSnapshot.getIsin(),
                instrumentSnapshot.getSecId(),
                instrumentSnapshot.getBoardId(),
                instrumentSnapshot.getShortName(),
                instrumentSnapshot.getName(),
                instrumentSnapshot.getSource(),
                instrumentSnapshot.getFetchedAt(),
                bondDetailsToDto(bondSnapshot)
        );
    }

    public CurrencySnapshotDto currencySnapshotToDto(CurrencySnapshot currencySnapshot) {
        return new CurrencySnapshotDto(
                currencySnapshot.getId(),
                currencySnapshot.getCurrency(),
                currencySnapshot.getRateToRub(),
                currencySnapshot.getSource().name(),
                currencySnapshot.getRelevantAt(),
                currencySnapshot.getFetchedAt()
        );
    }

    private BondDetailsDto bondDetailsToDto(BondSnapshot bondSnapshot) {
        return new BondDetailsDto(
                bondSnapshot.getTradeDate(),
                bondSnapshot.getSettleDate(),
                bondSnapshot.getMaturityDate(),
                bondSnapshot.getOfferDate(),
                currencyRateToDto(bondSnapshot.getFaceCurrency(), bondSnapshot.getFaceCurrencySnapshot()),
                currencyRateToDto(
                        bondSnapshot.getSettlementCurrency(),
                        bondSnapshot.getSettlementCurrencySnapshot()
                ),
                bondSnapshot.getFaceValue(),
                bondSnapshot.getInitialFaceValue(),
                bondSnapshot.getLotSize(),
                bondSnapshot.getCleanPrice(),
                bondSnapshot.getPriceSource().name(),
                bondSnapshot.getAccruedInterest(),
                bondSnapshot.getEffectiveYield(),
                bondSnapshot.getDurationDays(),
                bondSnapshot.getYieldDate(),
                bondSnapshot.getYieldDateType(),
                bondSnapshot.getCouponType().name(),
                bondSnapshot.getCouponFrequency(),
                bondSnapshot.getCouponPeriodDays(),
                bondSnapshot.getCouponValue(),
                bondSnapshot.getCouponPercent(),
                bondSnapshot.getNextCouponDate(),
                bondSnapshot.getCashFlows().stream()
                        .sorted(Comparator.comparing(BondCashFlow::getPaymentDate).thenComparing(BondCashFlow::getType))
                        .map(this::cashFlowToDto)
                        .toList()
        );
    }

    private CurrencyRateDto currencyRateToDto(String currency, CurrencySnapshot currencySnapshot) {
        if (currencySnapshot == null) {
            if (!CurrencySnapshot.RUB.equals(currency)) {
                throw new IllegalStateException("Snapshot has no rate to ruble; currency=" + currency);
            }

            return new CurrencyRateDto(CurrencySnapshot.RUB, BigDecimal.ONE, null, null, null);
        }

        return new CurrencyRateDto(
                currencySnapshot.getCurrency(),
                currencySnapshot.getRateToRub(),
                currencySnapshot.getId(),
                currencySnapshot.getSource().name(),
                currencySnapshot.getRelevantAt()
        );
    }

    private BondCashFlowDto cashFlowToDto(BondCashFlow cashFlow) {
        return new BondCashFlowDto(
                cashFlow.getType().name(),
                cashFlow.getPaymentDate(),
                cashFlow.getStartDate(),
                cashFlow.getFaceValue(),
                cashFlow.getAmount(),
                cashFlow.getRatePercent()
        );
    }
}
