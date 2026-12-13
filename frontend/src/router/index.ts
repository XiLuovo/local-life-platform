import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      component: () => import('@/layouts/UserLayout.vue'),
      children: [
        { path: '', name: 'discover', component: () => import('@/views/user/DiscoverView.vue') },
        { path: 'menu', name: 'menu', component: () => import('@/views/user/MenuView.vue') },
        { path: 'community', name: 'community', component: () => import('@/views/user/CommunityView.vue') },
        { path: 'orders', name: 'user-orders', component: () => import('@/views/user/OrdersView.vue'), meta: { userAuth: true } },
        { path: 'profile', name: 'profile', component: () => import('@/views/user/ProfileView.vue') },
      ],
    },
    { path: '/login', name: 'user-login', component: () => import('@/views/user/LoginView.vue') },
    { path: '/shop/:id', name: 'shop-detail', component: () => import('@/views/user/ShopDetailView.vue') },
    { path: '/checkout', name: 'checkout', component: () => import('@/views/user/CheckoutView.vue'), meta: { userAuth: true } },
    { path: '/admin/login', name: 'admin-login', component: () => import('@/views/admin/AdminLoginView.vue') },
    {
      path: '/admin',
      component: () => import('@/layouts/AdminLayout.vue'),
      meta: { adminAuth: true },
      children: [
        { path: '', redirect: '/admin/dashboard' },
        { path: 'dashboard', name: 'admin-dashboard', component: () => import('@/views/admin/DashboardView.vue') },
        { path: 'catalog', name: 'admin-catalog', component: () => import('@/views/admin/CatalogView.vue') },
        { path: 'vouchers', name: 'admin-vouchers', component: () => import('@/views/admin/VouchersView.vue') },
        { path: 'orders', name: 'admin-orders', component: () => import('@/views/admin/AdminOrdersView.vue') },
        { path: 'notifications', name: 'admin-notifications', component: () => import('@/views/admin/NotificationsView.vue') },
      ],
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
  scrollBehavior: () => ({ top: 0 }),
})

router.beforeEach((to) => {
  if (to.matched.some((record) => record.meta.userAuth)) {
    const hasUser = Boolean(localStorage.getItem('local-life:user'))
    if (!hasUser) return { name: 'user-login', query: { redirect: to.fullPath } }
  }
  if (to.matched.some((record) => record.meta.adminAuth)) {
    const hasAdmin = Boolean(localStorage.getItem('local-life:admin'))
    if (!hasAdmin) return { name: 'admin-login' }
  }
})

export default router
