package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoePackageRequest;
import com.ikonex.ibs_api.customer.dto.PppoePackageResponse;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PppoePackageService {

    private final PppoePackageRepository pppoePackageRepository;

    @Transactional
    public PppoePackageResponse createPackage(PppoePackageRequest request) {
        if (request.getName() == null || request.getName().trim().isEmpty()) {
            throw new ApiException("Package name is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getUploadSpeed() == null) {
            throw new ApiException("Upload speed is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getDownloadSpeed() == null) {
            throw new ApiException("Download speed is required", HttpStatus.BAD_REQUEST);
        }
        if (request.getDurationDays() == null || request.getDurationDays() <= 0) {
            throw new ApiException("Duration days is required and must be greater than zero", HttpStatus.BAD_REQUEST);
        }
        if (request.getMaxDevices() != null && request.getMaxDevices() < 1) {
            throw new ApiException("maxDevices must be at least 1", HttpStatus.BAD_REQUEST);
        }

        if (pppoePackageRepository.findByName(request.getName()).isPresent()) {
            throw new ApiException("Package with name already exists", HttpStatus.CONFLICT);
        }

        PppoePackage pkg = PppoePackage.builder()
                .name(request.getName())
                .uploadSpeed(request.getUploadSpeed())
                .downloadSpeed(request.getDownloadSpeed())
                .durationDays(request.getDurationDays())
                .mikrotikRateLimit(request.getMikrotikRateLimit())
                .maxDevices(request.getMaxDevices() != null ? request.getMaxDevices() : 1)
                .isActive(true)
                .build();

        PppoePackage saved = pppoePackageRepository.save(pkg);

        return PppoePackageResponse.builder()
                .id(saved.getId())
                .name(saved.getName())
                .uploadSpeed(saved.getUploadSpeed())
                .downloadSpeed(saved.getDownloadSpeed())
                .durationDays(saved.getDurationDays())
                .mikrotikRateLimit(saved.getMikrotikRateLimit())
                .maxDevices(saved.getMaxDevices())
                .build();
    }

    public List<PppoePackageResponse> getAllPackages() {
        return pppoePackageRepository.findAll().stream()
                .map(pkg -> PppoePackageResponse.builder()
                        .id(pkg.getId())
                        .name(pkg.getName())
                        .uploadSpeed(pkg.getUploadSpeed())
                        .downloadSpeed(pkg.getDownloadSpeed())
                        .durationDays(pkg.getDurationDays())
                        .mikrotikRateLimit(pkg.getMikrotikRateLimit())
                        .maxDevices(pkg.getMaxDevices())
                        .build())
                .collect(Collectors.toList());
    }

    public PppoePackageResponse getPackageById(UUID id) {
        PppoePackage pkg = pppoePackageRepository.findById(id)
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));

        return PppoePackageResponse.builder()
                .id(pkg.getId())
                .name(pkg.getName())
                .uploadSpeed(pkg.getUploadSpeed())
                .downloadSpeed(pkg.getDownloadSpeed())
                .durationDays(pkg.getDurationDays())
                .mikrotikRateLimit(pkg.getMikrotikRateLimit())
                .maxDevices(pkg.getMaxDevices())
                .build();
    }
}
