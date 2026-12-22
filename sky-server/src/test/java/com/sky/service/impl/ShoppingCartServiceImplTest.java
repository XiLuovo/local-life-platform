package com.sky.service.impl;

import com.sky.dto.ShoppingCartDTO;
import com.sky.entity.ShoppingCart;
import com.sky.exception.ShoppingCartBusinessException;
import com.sky.mapper.DishMapper;
import com.sky.mapper.SetmealMapper;
import com.sky.mapper.ShoppingCartMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShoppingCartServiceImplTest {

    @Mock
    private ShoppingCartMapper shoppingCartMapper;
    @Mock
    private DishMapper dishMapper;
    @Mock
    private SetmealMapper setmealMapper;

    @InjectMocks
    private ShoppingCartServiceImpl shoppingCartService;

    @Test
    void addRejectsRequestsWithoutExactlyOneProductId() {
        assertThatThrownBy(() -> shoppingCartService.addShoppingCart(new ShoppingCartDTO()))
                .isInstanceOf(ShoppingCartBusinessException.class);
        assertThatThrownBy(() -> shoppingCartService.addShoppingCart(
                cartItem(101L, 202L)))
                .isInstanceOf(ShoppingCartBusinessException.class);
        assertThatThrownBy(() -> shoppingCartService.addShoppingCart(null))
                .isInstanceOf(ShoppingCartBusinessException.class);

        verifyNoInteractions(shoppingCartMapper, dishMapper, setmealMapper);
    }

    @Test
    void subtractRejectsRequestsWithoutExactlyOneProductId() {
        assertThatThrownBy(() -> shoppingCartService.subShoppingCart(new ShoppingCartDTO()))
                .isInstanceOf(ShoppingCartBusinessException.class);
        assertThatThrownBy(() -> shoppingCartService.subShoppingCart(
                cartItem(101L, 202L)))
                .isInstanceOf(ShoppingCartBusinessException.class);
        assertThatThrownBy(() -> shoppingCartService.subShoppingCart(null))
                .isInstanceOf(ShoppingCartBusinessException.class);

        verifyNoInteractions(shoppingCartMapper, dishMapper, setmealMapper);
    }

    @Test
    void acceptsRequestsWithExactlyOneProductId() {
        ShoppingCart existingCart = ShoppingCart.builder().id(1L).number(2).build();
        when(shoppingCartMapper.list(any(ShoppingCart.class)))
                .thenReturn(Collections.singletonList(existingCart));

        shoppingCartService.addShoppingCart(cartItem(101L, null));
        shoppingCartService.addShoppingCart(cartItem(null, 202L));
        shoppingCartService.subShoppingCart(cartItem(101L, null));
        shoppingCartService.subShoppingCart(cartItem(null, 202L));

        verify(shoppingCartMapper, times(4)).updateNumberById(existingCart);
    }

    private static ShoppingCartDTO cartItem(Long dishId, Long setmealId) {
        ShoppingCartDTO item = new ShoppingCartDTO();
        item.setDishId(dishId);
        item.setSetmealId(setmealId);
        return item;
    }
}
