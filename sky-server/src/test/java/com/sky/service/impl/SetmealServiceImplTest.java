package com.sky.service.impl;

import com.sky.dto.SetmealDTO;
import com.sky.entity.Setmeal;
import com.sky.entity.SetmealDish;
import com.sky.exception.BaseException;
import com.sky.mapper.SetmealDishMapper;
import com.sky.mapper.SetmealMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class SetmealServiceImplTest {

    @Mock
    private SetmealMapper setmealMapper;
    @Mock
    private SetmealDishMapper setmealDishMapper;
    @InjectMocks
    private SetmealServiceImpl setmealService;

    @ParameterizedTest
    @NullAndEmptySource
    void saveRequiresDishesBeforeWriting(List<SetmealDish> dishes) {
        SetmealDTO request = new SetmealDTO();
        request.setSetmealDishes(dishes);

        assertThatThrownBy(() -> setmealService.saveWithDish(request))
                .isInstanceOf(BaseException.class).hasMessage("套餐至少需要一道菜品");

        verifyNoInteractions(setmealMapper, setmealDishMapper);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void updateRequiresDishesBeforeReplacingExistingLinks(List<SetmealDish> dishes) {
        SetmealDTO request = new SetmealDTO();
        request.setId(20L);
        request.setSetmealDishes(dishes);

        assertThatThrownBy(() -> setmealService.update(request))
                .isInstanceOf(BaseException.class).hasMessage("套餐至少需要一道菜品");

        verifyNoInteractions(setmealMapper, setmealDishMapper);
    }

    @Test
    void saveLinksDishesToTheGeneratedSetmealId() {
        SetmealDTO request = new SetmealDTO();
        SetmealDish dish = SetmealDish.builder().dishId(101L).build();
        request.setSetmealDishes(Collections.singletonList(dish));
        doAnswer(call -> {
            Setmeal saved = call.getArgument(0);
            saved.setId(20L);
            return null;
        }).when(setmealMapper).insert(any(Setmeal.class));

        setmealService.saveWithDish(request);

        verify(setmealDishMapper).insertBatch(request.getSetmealDishes());
        assertThat(dish.getSetmealId()).isEqualTo(20L);
    }

    @Test
    void updateReplacesLinksForTheRequestedSetmeal() {
        SetmealDTO request = new SetmealDTO();
        request.setId(20L);
        SetmealDish dish = SetmealDish.builder().dishId(101L).build();
        request.setSetmealDishes(Collections.singletonList(dish));

        setmealService.update(request);

        verify(setmealDishMapper).deleteBySetmealId(20L);
        verify(setmealDishMapper).insertBatch(request.getSetmealDishes());
        assertThat(dish.getSetmealId()).isEqualTo(20L);
    }
}
