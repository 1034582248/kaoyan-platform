import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '../store/user'

const routes = [
  { path: '/login', component: () => import('../views/Login.vue') },
  { path: '/register', component: () => import('../views/Register.vue') },
  {
    path: '/',
    component: () => import('../layout/MainLayout.vue'),
    redirect: '/home',
    children: [
      { path: 'home', name: '首页', component: () => import('../views/Home.vue') },
      { path: 'schools', name: '院校信息', component: () => import('../views/SchoolList.vue') },
      { path: 'schools/:id', name: '院校详情', component: () => import('../views/SchoolDetail.vue') },
      { path: 'intent', name: '报考意向', component: () => import('../views/Intent.vue') },
      { path: 'recommend', name: '智能推荐', component: () => import('../views/Recommend.vue') },
      { path: 'compare', name: '院校对比', component: () => import('../views/Compare.vue') },
      { path: 'profile', name: '个人中心', component: () => import('../views/Profile.vue') },
      { path: 'admin/enrollments', name: '考研信息管理', component: () => import('../views/admin/EnrollmentManage.vue'), meta: { admin: true } },
      { path: 'admin/schools', name: '院校管理', component: () => import('../views/admin/SchoolManage.vue'), meta: { admin: true } },
      { path: 'admin/news', name: '资讯管理', component: () => import('../views/admin/NewsManage.vue'), meta: { admin: true } },
      { path: 'admin/users', name: '用户管理', component: () => import('../views/admin/UserManage.vue'), meta: { admin: true } },
      { path: 'admin/eval', name: '推荐评测', component: () => import('../views/admin/RecommendEval.vue'), meta: { admin: true } },
      { path: 'admin/logs', name: '操作日志', component: () => import('../views/admin/LogList.vue'), meta: { admin: true } }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/home' }
]

const router = createRouter({ history: createWebHistory(), routes })

router.beforeEach(to => {
  const store = useUserStore()
  if (to.path !== '/login' && to.path !== '/register' && !store.isLoggedIn) {
    return '/login'
  }
  if (to.meta?.admin && !store.isAdmin) {
    return '/home'
  }
  return true
})

export default router
