package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.infrastructure.entity.Location;
import com.ikonex.ibs_api.network.infrastructure.entity.Station;
import com.ikonex.ibs_api.network.infrastructure.repository.LocationRepository;
import com.ikonex.ibs_api.network.infrastructure.repository.StationRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stations and locations by id, limited to the caller's company (a station belongs to the
 * company of its location, blueprint D-03). One outside the caller's company is reported
 * as not found.
 */
@Component
@RequiredArgsConstructor
public class StationScopeGuard {

    private final StationRepository stationRepository;
    private final LocationRepository locationRepository;
    private final CompanyAccess companyAccess;

    @Transactional(readOnly = true)
    public Station requireStation(Long stationIdxno) {
        Station station = stationIdxno == null ? null : stationRepository.findById(stationIdxno).orElse(null);
        if (station == null || station.getLocation() == null
                || !companyAccess.allows(station.getLocation().getCompanyId())) {
            throw new ApiException("Station not found", HttpStatus.NOT_FOUND);
        }
        return station;
    }

    @Transactional(readOnly = true)
    public Location requireLocation(Long locationIdxno, String notFoundMessage) {
        Location location = locationIdxno == null ? null : locationRepository.findById(locationIdxno).orElse(null);
        if (location == null || !companyAccess.allows(location.getCompanyId())) {
            throw new ApiException(notFoundMessage, HttpStatus.NOT_FOUND);
        }
        return location;
    }
}
