package com.sky.interceptor;

import com.sky.constant.JwtClaimsConstant;
import com.sky.context.BaseContext;
import com.sky.properties.JwtProperties;
import com.sky.utils.JwtUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.NestedServletException;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class JwtTokenAdminInterceptorTest {

    private static final String TEST_SECRET = "admin-interceptor-regression-test-secret";
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        BaseContext.removeCurrentId();
        JwtProperties properties = new JwtProperties();
        properties.setAdminSecretKey(TEST_SECRET);
        properties.setAdminTokenName("token");
        JwtTokenAdminInterceptor interceptor = new JwtTokenAdminInterceptor();
        ReflectionTestUtils.setField(interceptor, "jwtProperties", properties);
        mvc = MockMvcBuilders.standaloneSetup(new AdminProbeController())
                .addInterceptors(interceptor)
                .build();
    }

    @AfterEach
    void tearDown() {
        BaseContext.removeCurrentId();
    }

    @Test
    void sequentialRequestsOnTheSameThreadDoNotRetainAnotherAdminsIdentity() throws Exception {
        mvc.perform(get("/test/admin/current").header("token", tokenFor(101L)))
                .andExpect(status().isOk())
                .andExpect(content().string("101"));
        assertNull(BaseContext.getCurrentId());

        mvc.perform(get("/test/admin/current"))
                .andExpect(status().isUnauthorized());
        assertNull(BaseContext.getCurrentId());

        mvc.perform(get("/test/admin/current").header("token", tokenFor(202L)))
                .andExpect(status().isOk())
                .andExpect(content().string("202"));
        assertNull(BaseContext.getCurrentId());
    }

    @Test
    void handlerFailureAlsoClearsTheAdminsIdentity() {
        assertThrows(NestedServletException.class,
                () -> mvc.perform(get("/test/admin/fail").header("token", tokenFor(101L))));
        assertNull(BaseContext.getCurrentId());
    }

    private static String tokenFor(long employeeId) {
        Map<String, Object> claims = new HashMap<>();
        claims.put(JwtClaimsConstant.EMP_ID, employeeId);
        return JwtUtil.createJWT(TEST_SECRET, 60_000, claims);
    }

    @RestController
    public static class AdminProbeController {
        @GetMapping("/test/admin/current")
        public Long currentEmployee() {
            return BaseContext.getCurrentId();
        }

        @GetMapping("/test/admin/fail")
        public Long fail() {
            throw new IllegalStateException("simulated handler failure");
        }
    }
}
