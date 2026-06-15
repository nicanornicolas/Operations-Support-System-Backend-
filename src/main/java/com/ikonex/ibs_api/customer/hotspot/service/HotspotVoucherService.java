package com.ikonex.ibs_api.customer.hotspot.service;

import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherCode;
import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherPackage;
import com.ikonex.ibs_api.customer.hotspot.repository.HotspotVoucherCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotVoucherService {

    private final HotspotVoucherCodeRepository voucherRepository;
    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;
    private final SecureRandom random = new SecureRandom();

    @Transactional
    public HotspotVoucherCode createVoucher(HotspotVoucherPackage pkg, String mpesaRef, BigDecimal amount) {
        String code = generateUniqueCode();
        
        HotspotVoucherCode voucher = HotspotVoucherCode.builder()
                .code(code)
                .hotspotPackage(pkg)
                .amountPaid(amount)
                .mpesaReference(mpesaRef)
                .noOfUsers(pkg.getNoOfUsers())
                .isUsed(false)
                .build();
        
        HotspotVoucherCode saved = voucherRepository.save(voucher);
        log.info("[Hotspot-Voucher] Generated voucher: {} for package: {}", code, pkg.getName());
        return saved;
    }

    public Optional<HotspotVoucherCode> findByCode(String code) {
        return voucherRepository.findByCode(code.toUpperCase());
    }

    @Transactional
    public void markAsUsed(HotspotVoucherCode voucher) {
        voucher.setIsUsed(true);
        voucher.setUsedAt(LocalDateTime.now());
        // Set expiry based on package duration
        voucher.setExpiresAt(LocalDateTime.now().plusHours(voucher.getHotspotPackage().getDurationHours()));
        voucherRepository.save(voucher);
    }

    private String generateUniqueCode() {
        String code;
        do {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
            }
            code = sb.toString();
        } while (voucherRepository.findByCode(code).isPresent());
        return code;
    }
}
