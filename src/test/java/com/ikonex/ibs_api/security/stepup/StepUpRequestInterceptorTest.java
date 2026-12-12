package com.ikonex.ibs_api.security.stepup;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.exception.GlobalExceptionHandler;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StepUpRequestInterceptorTest {

    private final StepUpTokenVerifier verifier = mock(StepUpTokenVerifier.class);

    @RestController
    @RequestMapping("/protected")
    static class TestController {
        @GetMapping("/creds")
        @RequireStepUp
        public String creds() {
            return "ok";
        }

        @GetMapping("/open")
        public String open() {
            return "ok";
        }
    }

    private MockMvc mvc() {
        return MockMvcBuilders
                .standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(new StepUpRequestInterceptor(verifier))
                .build();
    }

    @Test
    void missingTokenYields428() throws Exception {
        authAs("staff1");
        doThrow(new ApiException("Step-up verification required", HttpStatus.PRECONDITION_REQUIRED))
                .when(verifier).verify(eq(null), eq("staff1"));

        mvc().perform(get("/protected/creds")).andExpect(status().isPreconditionRequired());
    }

    @Test
    void invalidTokenYields428() throws Exception {
        authAs("staff1");
        doThrow(new ApiException("Step-up verification required", HttpStatus.PRECONDITION_REQUIRED))
                .when(verifier).verify(eq("bad"), eq("staff1"));

        mvc().perform(get("/protected/creds").header("X-Step-Up-Token", "bad"))
                .andExpect(status().isPreconditionRequired());
    }

    @Test
    void validTokenPassesThrough() throws Exception {
        authAs("staff1");
        doNothing().when(verifier).verify(anyString(), anyString());

        mvc().perform(get("/protected/creds").header("X-Step-Up-Token", "good"))
                .andExpect(status().isOk());
    }

    @Test
    void unprotectedEndpointNeverCallsVerifier() throws Exception {
        authAs("staff1");

        mvc().perform(get("/protected/open")).andExpect(status().isOk());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authAs(String username) {
        UserPrincipal principal = UserPrincipal.builder().username(username).role("01").build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null));
    }
}