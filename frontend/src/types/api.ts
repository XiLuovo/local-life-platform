export interface ApiResult<T> {
  code: number
  msg?: string
  data: T
}

export interface PageResult<T> {
  total: number
  records: T[]
}

export interface UserSession {
  id: number
  phone: string
  name: string
  avatar?: string
  token: string
}

export interface AdminSession {
  id: number
  userName: string
  name: string
  token: string
}

export interface ShopType {
  id: number
  name: string
  icon?: string
  sort: number
}

export interface Shop {
  id: number
  name: string
  typeId: number
  images?: string
  area?: string
  address?: string
  avgPrice?: number
  sold?: number
  comments?: number
  score?: number
  openHours?: string
  distance?: number
}

export interface Voucher {
  id: number
  shopId: number
  title: string
  subTitle?: string
  rules?: string
  payValue: number
  actualValue: number
  type: number
  status: number
  stock?: number
  beginTime?: string
  endTime?: string
}

export interface VoucherOrderStatus {
  orderId: string
  status: 'PENDING' | 'SUCCESS' | 'FAILED'
  message?: string
}

export interface Category {
  id: number
  type: number
  name: string
  sort: number
  status: number
}

export interface DishFlavor {
  id?: number
  dishId?: number
  name: string
  value: string
}

export interface Dish {
  id: number
  name: string
  categoryId: number
  price: number
  image?: string
  description?: string
  status: number
  flavors?: DishFlavor[]
}

export interface Setmeal {
  id: number
  categoryId: number
  name: string
  price: number
  status: number
  description?: string
  image?: string
}

export interface CartItem {
  id: number
  name: string
  dishId?: number
  setmealId?: number
  dishFlavor?: string
  number: number
  amount: number
  image?: string
}

export interface Address {
  id?: number
  consignee: string
  phone: string
  sex: string
  provinceCode?: string
  provinceName?: string
  cityCode?: string
  cityName?: string
  districtCode?: string
  districtName?: string
  detail: string
  label?: string
  isDefault?: number
}

export interface Order {
  id: number
  number: string
  status: number
  amount: number
  orderTime?: string
  estimatedDeliveryTime?: string
  checkoutTime?: string
  consignee?: string
  phone?: string
  address?: string
  remark?: string
  orderDishes?: string
}

export interface Blog {
  id: number
  shopId?: number
  userId?: number
  icon?: string
  name?: string
  title: string
  images?: string
  content: string
  liked?: number
  comments?: number
  isLike?: boolean
  createTime?: string
}

export interface BusinessData {
  turnover: number
  validOrderCount: number
  orderCompletionRate: number
  unitPrice: number
  newUsers: number
}

export interface OrderOverview {
  waitingOrders: number
  deliveredOrders: number
  completedOrders: number
  cancelledOrders: number
  allOrders: number
}

export interface DishOverview {
  sold: number
  discontinued: number
}

export interface SetmealOverview {
  sold: number
  discontinued: number
}

export interface MerchantNotification {
  id: string
  eventId: string
  orderId: string
  orderNumber: string
  content: string
  createdAt: string
  readAt?: string | null
}

export interface PaymentDailyStatistics {
  statDate: string
  paidOrderCount: number
  paidAmount: string
}
