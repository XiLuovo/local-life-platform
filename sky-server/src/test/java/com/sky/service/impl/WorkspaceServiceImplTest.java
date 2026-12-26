package com.sky.service.impl;

import com.sky.entity.Orders;
import com.sky.mapper.OrderMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkspaceServiceImplTest {

    @Mock
    private OrderMapper orderMapper;
    @InjectMocks
    private WorkspaceServiceImpl workspaceService;

    @Test
    void orderOverviewUsesTheSameHalfOpenDayForEveryStatusAndTheTotal() {
        List<Map<String, Object>> queries = new ArrayList<>();
        when(orderMapper.countByMap(anyMap())).thenAnswer(call -> {
            Map<String, Object> filters = call.getArgument(0);
            queries.add(new HashMap<>(filters));
            return 0;
        });

        LocalDate before = LocalDate.now();
        workspaceService.getOrderOverView();
        LocalDate after = LocalDate.now();

        assertThat(queries).extracting(query -> query.get("status"))
                .containsExactlyInAnyOrder(Orders.TO_BE_CONFIRMED, Orders.CONFIRMED,
                        Orders.COMPLETED, Orders.CANCELLED, null);
        LocalDateTime start = (LocalDateTime) queries.get(0).get("begin");
        assertThat(start).isIn(before.atStartOfDay(), after.atStartOfDay());
        assertThat(queries).allSatisfy(query -> {
            assertThat(query.get("begin")).isEqualTo(start);
            assertThat(query.get("end")).isEqualTo(start.plusDays(1));
        });
    }
}
