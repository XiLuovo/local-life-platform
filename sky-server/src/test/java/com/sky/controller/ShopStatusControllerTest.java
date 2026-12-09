package com.sky.controller;

import com.sky.constant.StatusConstant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShopStatusControllerTest {

    static Stream<Arguments> shopStatuses() {
        return Stream.of(
                Arguments.of(null, StatusConstant.DISABLE),
                Arguments.of(StatusConstant.DISABLE, StatusConstant.DISABLE),
                Arguments.of(StatusConstant.ENABLE, StatusConstant.ENABLE)
        );
    }

    @ParameterizedTest
    @MethodSource("shopStatuses")
    void bothEndpointsDefaultToClosedAndPreserveStoredStatus(Integer storedStatus, Integer expectedStatus) {
        RedisTemplate redisTemplate = mock(RedisTemplate.class);
        ValueOperations values = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(values.get("SHOP_STATUS")).thenReturn(storedStatus);

        com.sky.controller.admin.ShopController admin = new com.sky.controller.admin.ShopController();
        com.sky.controller.user.ShopController user = new com.sky.controller.user.ShopController();
        ReflectionTestUtils.setField(admin, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(user, "redisTemplate", redisTemplate);

        assertEquals(expectedStatus, admin.getStatus().getData());
        assertEquals(expectedStatus, user.getStatus().getData());
    }
}
