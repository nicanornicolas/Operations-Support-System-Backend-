package com.ikonex.ibs_api.paymentintegration.config;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentAccountStartupValidatorTest {

    @Mock
    private CompanyRepository companyRepository;

    @Mock
    private PaymentAccountRepository paymentAccountRepository;

    @InjectMocks
    private PaymentAccountStartupValidator validator;

    @Test
    void unknownActiveCompanyDoesNotBlockStartup() {
        Company company = new Company();
        company.setCode("CMPNSNSN");
        company.setIsActive(true);

        when(companyRepository.findByIsActiveTrue()).thenReturn(List.of(company));

        ApplicationArguments args = new DefaultApplicationArguments();

        assertDoesNotThrow(() -> validator.run(args));
    }

    @Test
    void knownActiveCompanyWithoutDefaultPaymentAccountStillBlocksStartup() {
        Company company = new Company();
        company.setCode("CMP-BDK-001");
        company.setIsActive(true);

        when(companyRepository.findByIsActiveTrue()).thenReturn(List.of(company));
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                "CMP-BDK-001", PaymentAccountType.PAYBILL)).thenReturn(Optional.empty());
        when(paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                "CMP-BDK-001", PaymentAccountType.TILL)).thenReturn(Optional.empty());

        ApplicationArguments args = new DefaultApplicationArguments();

        assertThrows(IllegalStateException.class, () -> validator.run(args));
    }
}
