package com.ikonex.ibs_api.systemsetup.service;


import com.ikonex.ibs_api.systemsetup.entity.SysParameter;
import com.ikonex.ibs_api.systemsetup.repository.SysParameterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SystemParameterService {

    private final SysParameterRepository repository;

    public Map<String, List<String>> getParameters()
    {
       return repository.findAll()
                .stream()
                .collect(Collectors.groupingBy(SysParameter::getParamCode,Collectors.mapping(SysParameter::getParamName,Collectors.toList())));
    }
}