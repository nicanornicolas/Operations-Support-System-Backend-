package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.*;
import com.ikonex.ibs_api.authentication.entity.User;
import com.ikonex.ibs_api.authentication.repository.UserRepository;
import com.ikonex.ibs_api.common.exception.ApiException;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    // 🔹 REGISTER USER
    public AuthResponse register(RegisterRequest request) {

        if (userRepository.existsByUsername(request.getUsername())) {
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        }

        if (request.getEmail() != null &&
                userRepository.existsByEmail(request.getEmail())) {
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        }

        if (request.getPhoneNumber() != null &&
                userRepository.existsByPhoneNumber(request.getPhoneNumber())) {
            throw new ApiException("Phone number already exists", HttpStatus.CONFLICT);
        }

        User user = User.builder()
                .username(request.getUsername())
                .userId(generateUserId())
                .password(passwordEncoder.encode(request.getPassword()))
                .role(request.getRole())
                .fname(request.getFname())
                .middleName(request.getMiddleName())
                .otherName(request.getOtherName())
                .email(request.getEmail())
                .phoneNumber(request.getPhoneNumber())
                .isactive(true)
                .build();

        userRepository.save(user);

        return AuthResponse.builder()
                .username(user.getUsername())
                .role(user.getRole())
                .build();
    }

    // 🔹 LOGIN
    public AuthResponse login(LoginRequest request) {

        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() ->
                        new ApiException("Invalid username or password",
                                HttpStatus.UNAUTHORIZED));

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new ApiException("Invalid username or password",
                    HttpStatus.UNAUTHORIZED);
        }

        if (!Boolean.TRUE.equals(user.getIsactive())) {
            throw new ApiException("Account is inactive",
                    HttpStatus.FORBIDDEN);
        }

        return AuthResponse.builder()
                .username(user.getUsername())
                .role(user.getRole())
                .build();
    }

    private String generateUserId() {
        return "U" + System.currentTimeMillis();
    }
}