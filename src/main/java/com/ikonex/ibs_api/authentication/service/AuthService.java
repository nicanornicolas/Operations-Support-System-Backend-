package com.ikonex.ibs_api.authentication.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.ikonex.ibs_api.authentication.dto.AdminResetPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.dto.RegisterRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordRequest;
import com.ikonex.ibs_api.authentication.entity.User;
import com.ikonex.ibs_api.authentication.repository.UserRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil; 
    private final CustomerRepository customerRepository;

    public AuthResponse register(RegisterRequest request) {
  
        if (!roleRepository.existsByRoleCode(request.getRole())) {
            throw new ApiException("Invalid role code: " + request.getRole(), HttpStatus.BAD_REQUEST);
        }

        if (userRepository.existsByUsername(request.getUsername())) {
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        }

        if (request.getEmail() != null && userRepository.existsByEmail(request.getEmail())) {
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        }
  
        if (request.getPhoneNumber() != null && userRepository.existsByPhoneNumber(request.getPhoneNumber())) {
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
             //  .username(user.getUsername())
              //  .role(user.getRole())
                .build();
    }

    public AuthResponse login(LoginRequest request) {
        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() ->
                        new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED));

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED);
        }

        if (!Boolean.TRUE.equals(user.getIsactive())) {
            throw new ApiException("Account is inactive", HttpStatus.FORBIDDEN);
        }

        String token = jwtUtil.generateToken(user.getUsername(), user.getRole()); // ✅

        return AuthResponse.builder()
              //  .username(user.getUsername())
              //  .role(user.getRole())
                .token(token)                  
                .build();
    }

    private String generateUserId() {
        return "U" + System.currentTimeMillis();
    }
    
   

    public AuthResponse custLogin(LoginRequest request) {
        Customer customer = customerRepository.findByUsername(request.getUsername())
                .orElseThrow(() ->
                        new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED));

        if (!passwordEncoder.matches(request.getPassword(), customer.getPassword())) {
            throw new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED);
        }

        if (!Boolean.TRUE.equals(customer.getIsActive())) {
            throw new ApiException("Account is inactive", HttpStatus.FORBIDDEN);
        }

        if (!Boolean.TRUE.equals(customer.getCanLogin())) {
            throw new ApiException("Login not permitted for this account", HttpStatus.FORBIDDEN);
        }

        if (!Boolean.TRUE.equals(customer.getIsSubActive())) {
            throw new ApiException("Subscription is inactive, please renew", HttpStatus.FORBIDDEN);
        }

        String token = jwtUtil.generateToken(customer.getUsername(), customer.getRole());

        return AuthResponse.builder()           
                .token(token)
                .build();
    }
    
 // 🔹 SELF PASSWORD RESET (user knows current password)
    public void resetPassword(ResetPasswordRequest request) {

        // Validate new password matches confirm
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("New password and confirm password do not match",
                    HttpStatus.BAD_REQUEST);
        }

        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));

        // Verify current password
        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPassword())) {
            throw new ApiException("Current password is incorrect", HttpStatus.BAD_REQUEST);
        }

        // Prevent reusing same password
        if (passwordEncoder.matches(request.getNewPassword(), user.getPassword())) {
            throw new ApiException("New password must be different from current password",
                    HttpStatus.BAD_REQUEST);
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);
    }

    // 🔹 ADMIN PASSWORD RESET (admin resets any user by idxno)
    public void adminResetPassword(Long idxno, AdminResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("Passwords do not match", HttpStatus.BAD_REQUEST);
        }

        User user = userRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);
    }

    // 🔹 CUSTOMER SELF PASSWORD RESET
    public void resetCustomerPassword(ResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("Passwords do not match", HttpStatus.BAD_REQUEST);
        }

        Customer customer = customerRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));

        if (!passwordEncoder.matches(request.getCurrentPassword(), customer.getPassword())) {
            throw new ApiException("Current password is incorrect", HttpStatus.BAD_REQUEST);
        }

        if (passwordEncoder.matches(request.getNewPassword(), customer.getPassword())) {
            throw new ApiException("New password must be different from current password",
                    HttpStatus.BAD_REQUEST);
        }

        customer.setPassword(passwordEncoder.encode(request.getNewPassword()));
        customerRepository.save(customer);
    }

    // 🔹 ADMIN RESET CUSTOMER PASSWORD
    public void adminResetCustomerPassword(Long idxno, AdminResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("Passwords do not match", HttpStatus.BAD_REQUEST);
        }

        Customer customer = customerRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));

        customer.setPassword(passwordEncoder.encode(request.getNewPassword()));
        customerRepository.save(customer);
    }
}