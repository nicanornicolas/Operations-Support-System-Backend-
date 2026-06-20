package com.ikonex.ibs_api.authentication.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;
import lombok.Data;

@Data
@Entity
@Table(name = "apiuser")
public class ApiUser
{
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    private String username;

    private String email;

    private String phonenumber;

    private Integer loginattempts;

    private LocalDateTime accesstime;

    private Boolean locked;

    private String loginpassword;
}