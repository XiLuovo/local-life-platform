package com.sky.service.impl;

import com.sky.constant.StatusConstant;
import com.sky.dto.ShoppingCartDTO;
import com.sky.entity.Dish;
import com.sky.entity.Setmeal;
import com.sky.entity.ShoppingCart;
import com.sky.exception.ShoppingCartBusinessException;
import com.sky.mapper.DishMapper;
import com.sky.mapper.SetmealMapper;
import com.sky.mapper.ShoppingCartMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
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

    @ParameterizedTest
    @CsvSource({"101,", ",202"})
    void addRejectsMissingProducts(Long dishId, Long setmealId) {
        assertAddRejectedAsUnavailable(cartItem(dishId, setmealId));
    }

    @Test
    void addRejectsOffSaleDish() {
        when(dishMapper.getById(101L)).thenReturn(Dish.builder().status(StatusConstant.DISABLE).build());

        assertAddRejectedAsUnavailable(cartItem(101L, null));
    }

    @Test
    void offSaleSetmealCanBeRemovedButNotIncreased() {
        ShoppingCartDTO item = cartItem(null, 202L);
        ShoppingCart existing = ShoppingCart.builder().id(1L).setmealId(202L).number(1).build();
        when(shoppingCartMapper.list(any(ShoppingCart.class))).thenReturn(Collections.singletonList(existing));
        when(setmealMapper.getById(202L)).thenReturn(Setmeal.builder().status(StatusConstant.DISABLE).build());

        assertAddRejectedAsUnavailable(item);
        shoppingCartService.subShoppingCart(item);

        verify(shoppingCartMapper).deleteById(1L);
    }

    @Test
    void newCartItemsUseCatalogDetailsAndStartAtOne() {
        when(dishMapper.getById(101L)).thenReturn(Dish.builder().status(StatusConstant.ENABLE)
                .name("炒饭").price(BigDecimal.TEN).build());
        when(setmealMapper.getById(202L)).thenReturn(Setmeal.builder().status(StatusConstant.ENABLE)
                .name("午餐套餐").price(BigDecimal.valueOf(25)).build());

        shoppingCartService.addShoppingCart(cartItem(101L, null));
        shoppingCartService.addShoppingCart(cartItem(null, 202L));

        ArgumentCaptor<ShoppingCart> inserted = ArgumentCaptor.forClass(ShoppingCart.class);
        verify(shoppingCartMapper, times(2)).insert(inserted.capture());
        assertThat(inserted.getAllValues())
                .extracting(ShoppingCart::getName, ShoppingCart::getAmount, ShoppingCart::getNumber)
                .containsExactly(tuple("炒饭", BigDecimal.TEN, 1), tuple("午餐套餐", BigDecimal.valueOf(25), 1));
    }

    @Test
    void acceptsRequestsWithExactlyOneProductId() {
        when(dishMapper.getById(101L)).thenReturn(Dish.builder().status(StatusConstant.ENABLE).build());
        when(setmealMapper.getById(202L)).thenReturn(Setmeal.builder().status(StatusConstant.ENABLE).build());
        ShoppingCart existingCart = ShoppingCart.builder().id(1L).number(2).build();
        when(shoppingCartMapper.list(any(ShoppingCart.class)))
                .thenReturn(Collections.singletonList(existingCart));

        shoppingCartService.addShoppingCart(cartItem(101L, null));
        shoppingCartService.addShoppingCart(cartItem(null, 202L));
        shoppingCartService.subShoppingCart(cartItem(101L, null));
        shoppingCartService.subShoppingCart(cartItem(null, 202L));

        verify(shoppingCartMapper, times(4)).updateNumberById(existingCart);
    }

    private void assertAddRejectedAsUnavailable(ShoppingCartDTO item) {
        assertThatThrownBy(() -> shoppingCartService.addShoppingCart(item))
                .isInstanceOf(ShoppingCartBusinessException.class)
                .hasMessage("商品不存在或已停售，无法加入购物车");

        verify(shoppingCartMapper, never()).insert(any());
        verify(shoppingCartMapper, never()).updateNumberById(any());
    }

    private static ShoppingCartDTO cartItem(Long dishId, Long setmealId) {
        ShoppingCartDTO item = new ShoppingCartDTO();
        item.setDishId(dishId);
        item.setSetmealId(setmealId);
        return item;
    }
}
