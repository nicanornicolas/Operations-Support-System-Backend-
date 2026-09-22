package com.ikonex.ibs_api.provisioning.repository;

import java.util.List;

public interface NasRouterRepository {
    List<NasRouterRawRow> findNasRouters();
}
