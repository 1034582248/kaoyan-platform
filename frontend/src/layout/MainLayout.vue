<template>
  <el-container class="app-shell">
    <el-aside v-if="!isMobile" width="232px" class="app-aside">
      <SideMenu />
    </el-aside>

    <transition name="drawer-fade">
      <div v-if="isMobile && drawer" class="nav-mask" @click="drawer = false">
        <aside class="nav-drawer" @click.stop>
          <SideMenu @navigate="drawer = false" />
        </aside>
      </div>
    </transition>

    <el-container class="app-body">
      <el-header class="topbar" height="60px">
        <div class="topbar-left">
          <el-button v-if="isMobile" class="menu-toggle" text circle aria-label="展开导航" @click="drawer = true">
            <el-icon :size="20"><Expand /></el-icon>
          </el-button>
          <div class="topbar-title">考研信息管理与院校智能推荐平台</div>
        </div>
        <div class="topbar-right">
          <div class="user-chip">
            <span class="avatar">{{ avatarText }}</span>
            <span class="welcome">{{ store.user?.nickname || store.user?.username }}</span>
          </div>
          <el-tag v-if="store.isAdmin" size="small" type="danger" class="admin-tag">管理员</el-tag>
          <el-button link type="primary" class="logout-btn" @click="logout">退出登录</el-button>
        </div>
      </el-header>

      <el-main class="app-main">
        <div class="page-shell">
          <router-view />
        </div>
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Expand } from '@element-plus/icons-vue'
import SideMenu from './SideMenu.vue'
import { useUserStore } from '../store/user'

const router = useRouter()
const store = useUserStore()
const drawer = ref(false)
const isMobile = ref(false)
let mq = null
const onMqChange = e => {
  isMobile.value = e.matches
  if (!e.matches) drawer.value = false
}

const avatarText = computed(() => {
  const name = store.user?.nickname || store.user?.username || 'U'
  return String(name).slice(0, 1).toUpperCase()
})

function logout() {
  store.logout()
  router.push('/login')
}

onMounted(() => {
  mq = window.matchMedia('(max-width: 992px)')
  isMobile.value = mq.matches
  if (mq.addEventListener) mq.addEventListener('change', onMqChange)
  else mq.addListener(onMqChange)
})
onBeforeUnmount(() => {
  if (!mq) return
  if (mq.removeEventListener) mq.removeEventListener('change', onMqChange)
  else mq.removeListener(onMqChange)
})
</script>

<style scoped>
.app-shell { height: 100%; background: var(--c-bg); }
.app-aside {
  height: 100%;
  background: #fff;
  transition: width 0.2s ease;
  flex-shrink: 0;
  z-index: 5;
}
.app-body { height: 100%; min-width: 0; background: var(--c-bg); }
.topbar {
  height: 60px;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(8px);
  border-bottom: 1px solid var(--c-border-soft);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 24px;
  flex-shrink: 0;
  position: relative;
  z-index: 4;
}
.topbar-left { display: flex; align-items: center; gap: 6px; min-width: 0; }
.menu-toggle { margin-left: -6px; color: #334155; }
.topbar-title {
  font-weight: 600;
  font-size: 16px;
  color: var(--c-ink);
  letter-spacing: 0.3px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.topbar-right { display: flex; align-items: center; gap: 10px; flex-shrink: 0; }
.user-chip { display: flex; align-items: center; gap: 8px; }
.avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12.5px;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #60a5fa, #1d4ed8);
  box-shadow: 0 6px 12px -6px rgba(37, 99, 235, 0.7);
}
.welcome { color: #475569; font-size: 13.5px; font-weight: 500; }
.admin-tag { margin: 0; }
.logout-btn { font-size: 13.5px; }
.app-main {
  padding: 0;
  overflow: auto;
  background:
    radial-gradient(1100px 360px at 68% -120px, rgba(219, 234, 254, 0.55), transparent 70%),
    var(--c-bg);
}

.nav-mask {
  position: fixed;
  inset: 0;
  z-index: 2000;
  background: rgba(15, 23, 42, 0.45);
  display: flex;
}
.nav-drawer {
  width: 236px;
  height: 100%;
  background: #fff;
  box-shadow: 12px 0 32px -12px rgba(15, 23, 42, 0.35);
  animation: drawer-in 0.22s ease;
}
@keyframes drawer-in {
  from { transform: translateX(-24px); opacity: 0; }
  to { transform: translateX(0); opacity: 1; }
}
.drawer-fade-enter-active, .drawer-fade-leave-active { transition: opacity 0.18s ease; }
.drawer-fade-enter-from, .drawer-fade-leave-to { opacity: 0; }

@media (max-width: 768px) {
  .topbar { padding: 0 14px; }
  .topbar-title { font-size: 14.5px; }
  .welcome { display: none; }
  .logout-btn { margin-left: 0; }
}
</style>
