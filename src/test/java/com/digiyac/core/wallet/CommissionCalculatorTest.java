package com.digiyac.core.wallet;

import com.digiyac.core.common.Money;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CommissionCalculatorTest {

    @Test
    void escrowSettlementSplitsExactMinorUnitsAndAutoOffsetsRunnerDebt() {
        Money itemAmount = Money.ofMinor(500_000, "NGN");          // 5,000.00
        Money deliveryFee = Money.ofMinor(100_000, "NGN");         // 1,000.00
        Money currentRunnerDebt = Money.ofMinor(-30_000, "NGN");   // owes 300.00 from earlier cash runs
        Money debtLimit = Money.ofMinor(250_000, "NGN");           // 2,500.00 debt ceiling

        SettlementBreakdown result = CommissionCalculator.calculateEscrowSettlement(
                itemAmount, deliveryFee, 2000, currentRunnerDebt, debtLimit);

        assertThat(result.sellerCredit().amountMinor()).isEqualTo(500_000);
        assertThat(result.platformCommission().amountMinor()).isEqualTo(20_000);
        assertThat(result.runnerWalletDelta().amountMinor()).isEqualTo(80_000);
        assertThat(result.newRunnerWalletBalance().amountMinor()).isEqualTo(50_000);
        assertThat(result.cashPingsLocked()).isFalse();
    }

    @Test
    void cashOnDeliveryDebitsCommissionAndLocksCashPingsAtDebtCeiling() {
        Money deliveryFee = Money.ofMinor(100_000, "NGN");         // 1,000.00
        Money currentRunnerBalance = Money.ofMinor(-230_000, "NGN"); // owes 2,300.00
        Money debtLimit = Money.ofMinor(250_000, "NGN");           // 2,500.00 ceiling

        SettlementBreakdown result = CommissionCalculator.calculateCashOnDeliverySettlement(
                deliveryFee, 2000, currentRunnerBalance, debtLimit);

        assertThat(result.sellerCredit().amountMinor()).isZero();
        assertThat(result.platformCommission().amountMinor()).isEqualTo(20_000);
        assertThat(result.runnerWalletDelta().amountMinor()).isEqualTo(-20_000);
        assertThat(result.newRunnerWalletBalance().amountMinor()).isEqualTo(-250_000);
        assertThat(result.cashPingsLocked()).isTrue();
    }

    @Test
    void escrowPercentageRoundingPreservesExactSum() {
        Money itemAmount = Money.ofMinor(250_000, "NGN");
        Money deliveryFee = Money.ofMinor(33_333, "NGN");
        Money currentBalance = Money.ofMinor(0, "NGN");
        Money debtLimit = Money.ofMinor(250_000, "NGN");

        SettlementBreakdown result = CommissionCalculator.calculateEscrowSettlement(
                itemAmount, deliveryFee, 1500, currentBalance, debtLimit);

        long totalDistributed = result.platformCommission().amountMinor()
                + result.runnerWalletDelta().amountMinor();
        assertThat(totalDistributed).isEqualTo(deliveryFee.amountMinor());
    }
}
