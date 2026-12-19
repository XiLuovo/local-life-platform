package com.sky.service.impl;

import com.sky.exception.BaseException;
import com.sky.mapper.OrderMapper;
import com.sky.mapper.UserMapper;
import com.sky.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportServiceImplTest {
    private static final LocalDate BEGIN_AFTER_END = LocalDate.of(2024, 2, 2);
    private static final LocalDate END_BEFORE_BEGIN = LocalDate.of(2024, 2, 1);

    @Mock
    private OrderMapper orderMapper;
    @Mock
    private UserMapper userMapper;
    @Mock
    private WorkspaceService workspaceService;

    @InjectMocks
    private ReportServiceImpl reportService;

    @Test
    void turnoverStatisticsRejectsEndBeforeBegin() {
        assertThatThrownBy(() -> reportService.getTurnoverStatistics(BEGIN_AFTER_END, END_BEFORE_BEGIN))
                .isInstanceOf(BaseException.class);

        verifyNoInteractions(orderMapper, userMapper, workspaceService);
    }

    @Test
    void userStatisticsRejectsEndBeforeBegin() {
        assertThatThrownBy(() -> reportService.getUserStatistics(BEGIN_AFTER_END, END_BEFORE_BEGIN))
                .isInstanceOf(BaseException.class);

        verifyNoInteractions(orderMapper, userMapper, workspaceService);
    }

    @Test
    void orderStatisticsRejectsEndBeforeBegin() {
        assertThatThrownBy(() -> reportService.getOrderStatistics(BEGIN_AFTER_END, END_BEFORE_BEGIN))
                .isInstanceOf(BaseException.class);

        verifyNoInteractions(orderMapper, userMapper, workspaceService);
    }

    @Test
    void salesTop10RejectsEndBeforeBegin() {
        assertThatThrownBy(() -> reportService.getSalesTop10(BEGIN_AFTER_END, END_BEFORE_BEGIN))
                .isInstanceOf(BaseException.class);

        verifyNoInteractions(orderMapper, userMapper, workspaceService);
    }

    @Test
    void statisticsRejectMissingDateBounds() {
        assertThatThrownBy(() -> reportService.getTurnoverStatistics(null, END_BEFORE_BEGIN))
                .isInstanceOf(BaseException.class);
        assertThatThrownBy(() -> reportService.getUserStatistics(BEGIN_AFTER_END, null))
                .isInstanceOf(BaseException.class);
        assertThatThrownBy(() -> reportService.getOrderStatistics(null, null))
                .isInstanceOf(BaseException.class);
        assertThatThrownBy(() -> reportService.getSalesTop10(null, END_BEFORE_BEGIN))
                .isInstanceOf(BaseException.class);

        verifyNoInteractions(orderMapper, userMapper, workspaceService);
    }

    @Test
    void statisticsRejectDateRangesLongerThan366Days() {
        LocalDate begin = LocalDate.of(2023, 1, 1);
        LocalDate end = LocalDate.of(2024, 1, 2);

        assertThatThrownBy(() -> reportService.getTurnoverStatistics(begin, end))
                .isInstanceOf(BaseException.class);
        assertThatThrownBy(() -> reportService.getUserStatistics(begin, end))
                .isInstanceOf(BaseException.class);
        assertThatThrownBy(() -> reportService.getOrderStatistics(begin, end))
                .isInstanceOf(BaseException.class);
        assertThatThrownBy(() -> reportService.getSalesTop10(begin, end))
                .isInstanceOf(BaseException.class);

        verifyNoInteractions(orderMapper, userMapper, workspaceService);
    }

    @Test
    void salesTop10Allows366DayInclusiveRange() {
        LocalDate begin = LocalDate.of(2023, 1, 1);
        LocalDate end = LocalDate.of(2024, 1, 1);
        when(orderMapper.getSalesTop10(
                LocalDateTime.of(begin, LocalTime.MIN),
                LocalDateTime.of(end, LocalTime.MAX)))
                .thenReturn(Collections.emptyList());

        assertThat(reportService.getSalesTop10(begin, end).getNameList()).isEmpty();
    }
}
