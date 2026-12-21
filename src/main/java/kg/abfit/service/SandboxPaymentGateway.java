package kg.abfit.service;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** Тестовый режим (sandbox): «страница провайдера» — это {@code SandboxProviderController} в этом же приложении. */
@Component
public class SandboxPaymentGateway implements PaymentGateway {

    /** Имитация сбоя провайдера при возврате (для проверки ручной обработки); в обычной работе выключена. */
    private volatile boolean failRefunds;

    @Override
    public String checkoutUrl(String paymentRef) {
        return "/sandbox-pay/" + paymentRef;
    }

    @Override
    public boolean refund(String paymentRef, BigDecimal amount) {
        return !failRefunds;
    }

    public void setFailRefunds(boolean failRefunds) {
        this.failRefunds = failRefunds;
    }
}
