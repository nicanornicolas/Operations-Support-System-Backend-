package com.ikonex.ibs_api.systemsetup.repository;



import com.ikonex.ibs_api.systemsetup.entity.SysParameter;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SysParameterRepository extends JpaRepository<SysParameter, Long> 
  {
}