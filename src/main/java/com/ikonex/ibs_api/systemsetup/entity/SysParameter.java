package com.ikonex.ibs_api.systemsetup.entity;


import jakarta.persistence.*;
import lombok.Data;

@Entity
@Table(name = "sys_parameters")
@Data
public class SysParameter {

    @Id
    @Column(name = "idxno")
    private Long idxno;

    @Column(name = "param_code")
    private String paramCode;

    @Column(name = "param_name")
    private String paramName;

    @Column(name = "param_cat")
    private String paramCat;

    @Column(name = "param_assoc")
    private String paramAssoc;

    @Column(name = "item_code")
    private String itemCode;
}