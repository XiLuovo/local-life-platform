import { request } from './http'
import type {
  Address,
  Blog,
  CartItem,
  Category,
  Dish,
  Order,
  PageResult,
  Setmeal,
  Shop,
  ShopType,
  UserSession,
  Voucher,
  VoucherOrderStatus,
} from '@/types/api'

export const userApi = {
  sendCode: (phone: string) =>
    request<void>({ method: 'POST', url: '/user/user/code', params: { phone } }),
  login: (phone: string, code: string) =>
    request<UserSession>({ method: 'POST', url: '/user/user/login', data: { phone, code } }),
  profile: () => request<UserSession>({ url: '/user/user/me' }, 'user'),
  sign: () => request<void>({ method: 'POST', url: '/user/user/sign' }, 'user'),
  signCount: () => request<number>({ url: '/user/user/sign/count' }, 'user'),
  shopStatus: () => request<number | null>({ url: '/user/shop/status' }),
  shopTypes: () => request<ShopType[]>({ url: '/user/store-type/list' }),
  shopsByType: (typeId: number, current = 1) =>
    request<Shop[]>({ url: '/user/store/of/type', params: { typeId, current } }),
  searchShops: (name = '', current = 1) =>
    request<Shop[]>({ url: '/user/store/of/name', params: { name, current } }),
  shop: (id: string | number) => request<Shop>({ url: `/user/store/${id}` }),
  vouchers: (shopId: string | number) =>
    request<Voucher[]>({ url: `/user/voucher/list/${shopId}` }),
  seckill: (voucherId: string | number) =>
    request<string>({ method: 'POST', url: `/user/voucher-order/seckill/${voucherId}` }, 'user'),
  seckillStatus: (orderId: string | number) =>
    request<VoucherOrderStatus>({ url: `/user/voucher-order/${orderId}/status` }, 'user'),
  categories: (type?: 1 | 2) =>
    request<Category[]>({ url: '/user/category/list', params: { type } }, 'user'),
  dishes: (categoryId: string | number) =>
    request<Dish[]>({ url: '/user/dish/list', params: { categoryId } }, 'user'),
  setmeals: (categoryId: string | number) =>
    request<Setmeal[]>({ url: '/user/setmeal/list', params: { categoryId } }, 'user'),
  cart: () => request<CartItem[]>({ url: '/user/shoppingCart/list' }, 'user'),
  addCart: (data: { dishId?: number; setmealId?: number; dishFlavor?: string }) =>
    request<void>({ method: 'POST', url: '/user/shoppingCart/add', data }, 'user'),
  subCart: (data: { dishId?: number; setmealId?: number; dishFlavor?: string }) =>
    request<void>({ method: 'POST', url: '/user/shoppingCart/sub', data }, 'user'),
  clearCart: () => request<void>({ method: 'DELETE', url: '/user/shoppingCart/clean' }, 'user'),
  addresses: () => request<Address[]>({ url: '/user/addressBook/list' }, 'user'),
  defaultAddress: () => request<Address>({ url: '/user/addressBook/default' }, 'user'),
  createAddress: (data: Address) =>
    request<void>({ method: 'POST', url: '/user/addressBook', data }, 'user'),
  setDefaultAddress: (id: number) =>
    request<void>({ method: 'PUT', url: '/user/addressBook/default', data: { id } }, 'user'),
  submitOrder: (data: Record<string, unknown>) =>
    request<{ id: string; orderNumber: string; orderAmount: number; orderTime: string }>(
      { method: 'POST', url: '/user/order/submit', data },
      'user',
    ),
  payOrder: (orderNumber: string) =>
    request<Record<string, string>>(
      { method: 'PUT', url: '/user/order/payment', data: { orderNumber, payMethod: 1 } },
      'user',
    ),
  orders: (page = 1, pageSize = 10, status?: number) =>
    request<PageResult<Order>>(
      { url: '/user/order/historyOrders', params: { page, pageSize, status } },
      'user',
    ),
  cancelOrder: (id: string | number) =>
    request<void>({ method: 'PUT', url: `/user/order/cancel/${id}` }, 'user'),
  repeatOrder: (id: string | number) =>
    request<void>({ method: 'POST', url: `/user/order/repetition/${id}` }, 'user'),
  remindOrder: (id: string | number) =>
    request<void>({ url: `/user/order/reminder/${id}` }, 'user'),
  hotBlogs: (current = 1) => request<Blog[]>({ url: '/user/blog/hot', params: { current } }),
  likeBlog: (id: string | number) =>
    request<void>({ method: 'PUT', url: `/user/blog/like/${id}` }, 'user'),
}
