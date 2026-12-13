import { request } from './http'
import type {
  AdminSession,
  BusinessData,
  Category,
  Dish,
  DishOverview,
  Order,
  OrderOverview,
  MerchantNotification,
  PaymentDailyStatistics,
  PageResult,
  Setmeal,
  SetmealOverview,
  Voucher,
} from '@/types/api'

export const adminApi = {
  notifications: (beforeId?: string, limit = 20) =>
    request<MerchantNotification[]>({ url: '/admin/order-events/notifications', params: { beforeId, limit } }, 'admin'),
  readNotification: (id: string) =>
    request<void>({ method: 'PUT', url: `/admin/order-events/notifications/${id}/read` }, 'admin'),
  paymentStatistics: (begin: string, end = begin) =>
    request<PaymentDailyStatistics[]>({ url: '/admin/order-events/payment-statistics', params: { begin, end } }, 'admin'),
  login: (username: string, password: string) =>
    request<AdminSession>({ method: 'POST', url: '/admin/employee/login', data: { username, password } }),
  logout: () => request<void>({ method: 'POST', url: '/admin/employee/logout' }, 'admin'),
  businessData: () => request<BusinessData>({ url: '/admin/workspace/businessData' }, 'admin'),
  orderOverview: () => request<OrderOverview>({ url: '/admin/workspace/overviewOrders' }, 'admin'),
  dishOverview: () => request<DishOverview>({ url: '/admin/workspace/overviewDishes' }, 'admin'),
  setmealOverview: () => request<SetmealOverview>({ url: '/admin/workspace/overviewSetmeals' }, 'admin'),
  shopStatus: () => request<number | null>({ url: '/admin/shop/status' }, 'admin'),
  setShopStatus: (status: 0 | 1) =>
    request<void>({ method: 'PUT', url: `/admin/shop/${status}` }, 'admin'),
  categories: (params: Record<string, unknown>) =>
    request<PageResult<Category>>({ url: '/admin/category/page', params }, 'admin'),
  categoryList: (type: 1 | 2) =>
    request<Category[]>({ url: '/admin/category/list', params: { type } }, 'admin'),
  saveCategory: (data: Partial<Category>) =>
    request<void>({ method: data.id ? 'PUT' : 'POST', url: '/admin/category', data }, 'admin'),
  toggleCategory: (id: number, status: 0 | 1) =>
    request<void>({ method: 'POST', url: `/admin/category/status/${status}`, params: { id } }, 'admin'),
  deleteCategory: (id: number) =>
    request<void>({ method: 'DELETE', url: '/admin/category', params: { id } }, 'admin'),
  dishes: (params: Record<string, unknown>) =>
    request<PageResult<Dish & { categoryName?: string; updateTime?: string }>>(
      { url: '/admin/dish/page', params },
      'admin',
    ),
  saveDish: (data: Partial<Dish>) =>
    request<void>({ method: data.id ? 'PUT' : 'POST', url: '/admin/dish', data }, 'admin'),
  toggleDish: (id: number, status: 0 | 1) =>
    request<void>({ method: 'POST', url: `/admin/dish/status/${status}`, params: { id } }, 'admin'),
  deleteDish: (ids: number[]) =>
    request<void>({ method: 'DELETE', url: '/admin/dish', params: { ids } }, 'admin'),
  setmeals: (params: Record<string, unknown>) =>
    request<PageResult<Setmeal & { categoryName?: string; updateTime?: string }>>(
      { url: '/admin/setmeal/page', params },
      'admin',
    ),
  toggleSetmeal: (id: number, status: 0 | 1) =>
    request<void>({ method: 'POST', url: `/admin/setmeal/status/${status}`, params: { id } }, 'admin'),
  deleteSetmeal: (ids: number[]) =>
    request<void>({ method: 'DELETE', url: '/admin/setmeal', params: { ids } }, 'admin'),
  saveVoucher: (data: Partial<Voucher>, seckill = false) =>
    request<string>(
      { method: 'POST', url: seckill ? '/admin/voucher/seckill' : '/admin/voucher', data },
      'admin',
    ),
  orders: (params: Record<string, unknown>) =>
    request<PageResult<Order>>({ url: '/admin/order/conditionSearch', params }, 'admin'),
  orderStatistics: () =>
    request<{ toBeConfirmed: number; confirmed: number; deliveryInProgress: number }>(
      { url: '/admin/order/statistics' },
      'admin',
    ),
  confirmOrder: (id: number) =>
    request<void>({ method: 'PUT', url: '/admin/order/confirm', data: { id } }, 'admin'),
  rejectOrder: (id: number, rejectionReason: string) =>
    request<void>(
      { method: 'PUT', url: '/admin/order/rejection', data: { id, rejectionReason } },
      'admin',
    ),
  cancelOrder: (id: number, cancelReason: string) =>
    request<void>({ method: 'PUT', url: '/admin/order/cancel', data: { id, cancelReason } }, 'admin'),
  deliverOrder: (id: number) =>
    request<void>({ method: 'PUT', url: `/admin/order/delivery/${id}` }, 'admin'),
  completeOrder: (id: number) =>
    request<void>({ method: 'PUT', url: `/admin/order/complete/${id}` }, 'admin'),
}
