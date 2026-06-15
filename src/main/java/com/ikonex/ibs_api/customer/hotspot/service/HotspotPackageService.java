package com.ikonex.ibs_api.customer.hotspot.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.hotspot.dto.HotspotPackageResponse;
import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherPackage;
import com.ikonex.ibs_api.customer.hotspot.repository.HotspotVoucherPackageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class HotspotPackageService {

    private final HotspotVoucherPackageRepository packageRepository;

    public List<HotspotPackageResponse> getActivePackages() {
        return packageRepository.findByIsActiveTrue().stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    public HotspotVoucherPackage getPackageById(UUID id) {
        return packageRepository.findById(id)
                .orElseThrow(() -> new ApiException("Hotspot package not found", HttpStatus.NOT_FOUND));
    }

    public HotspotPackageResponse mapToResponse(HotspotVoucherPackage pkg) {
        return HotspotPackageResponse.builder()
                .id(pkg.getId())
                .name(pkg.getName())
                .price(pkg.getPrice())
                .duration(pkg.getDurationHours())
                .description(pkg.getSpeedProfile() + " speed, up to " + pkg.getNoOfUsers() + " users")
                .noOfUsers(pkg.getNoOfUsers())
                .build();
    }
}
