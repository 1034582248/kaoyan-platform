<template>
  <div class="side-menu">
    <div class="brand">
      <span class="brand-mark">研</span>
      <div class="brand-text">
        <span class="brand-name">考研智选平台</span>
        <span class="brand-sub">KAOYAN SMART CHOICE</span>
      </div>
    </div>
    <el-menu :default-active="activePath" router class="menu" @select="$emit('navigate')">
      <el-menu-item index="/home"><el-icon><HomeFilled /></el-icon><span>首页</span></el-menu-item>
      <el-menu-item index="/schools"><el-icon><School /></el-icon><span>院校信息</span></el-menu-item>
      <el-menu-item index="/intent"><el-icon><EditPen /></el-icon><span>报考意向</span></el-menu-item>
      <el-menu-item index="/recommend"><el-icon><MagicStick /></el-icon><span>智能推荐</span></el-menu-item>
      <el-menu-item index="/compare"><el-icon><DataAnalysis /></el-icon><span>院校对比</span></el-menu-item>
      <el-menu-item index="/profile"><el-icon><User /></el-icon><span>个人中心</span></el-menu-item>
      <template v-if="store.isAdmin">
        <div class="menu-group-title">系统管理</div>
        <el-menu-item index="/admin/enrollments"><el-icon><FolderAdd /></el-icon><span>考研信息管理</span></el-menu-item>
        <el-menu-item index="/admin/schools"><el-icon><School /></el-icon><span>院校管理</span></el-menu-item>
        <el-menu-item index="/admin/news"><el-icon><Notification /></el-icon><span>资讯管理</span></el-menu-item>
        <el-menu-item index="/admin/users"><el-icon><User /></el-icon><span>用户管理</span></el-menu-item>
        <el-menu-item index="/admin/eval"><el-icon><DataAnalysis /></el-icon><span>推荐评测</span></el-menu-item>
        <el-menu-item index="/admin/logs"><el-icon><Document /></el-icon><span>操作日志</span></el-menu-item>
      </template>
    </el-menu>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { HomeFilled, School, EditPen, MagicStick, DataAnalysis, User, FolderAdd, Document, Notification } from '@element-plus/icons-vue'
import { useUserStore } from '../store/user'

defineEmits(['navigate'])
const route = useRoute()
const store = useUserStore()

// 院校详情 /schools/:id 归属「院校信息」菜单高亮
const activePath = computed(() => {
  const p = route.path
  if (p.startsWith('/schools')) return '/schools'
  return p
})
</script>

<style scoped>
.side-menu {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #ffffff;
  border-right: 1px solid var(--c-border);
}
.brand {
  height: 64px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 18px;
  border-bottom: 1px solid var(--c-border-soft);
  margin-bottom: 8px;
}
.brand-mark {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 17px;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #3b82f6, #1d4ed8);
  box-shadow: 0 8px 16px -8px rgba(37, 99, 235, 0.85);
  flex-shrink: 0;
}
.brand-text { display: flex; flex-direction: column; line-height: 1.25; min-width: 0; }
.brand-name {
  font-size: 15px;
  font-weight: 700;
  color: var(--c-ink);
  letter-spacing: 0.5px;
  white-space: nowrap;
}
.brand-sub {
  font-size: 9px;
  letter-spacing: 1.3px;
  color: var(--c-text-3);
  white-space: nowrap;
}
.menu {
  --el-menu-bg-color: transparent;
  --el-menu-text-color: #475569;
  --el-menu-hover-bg-color: #f3f7fd;
  --el-menu-active-color: #1d4ed8;
  --el-menu-item-height: 44px;
  --el-menu-border-color: transparent;
  border-right: none;
  padding: 4px 12px 16px;
  overflow-y: auto;
  flex: 1;
}
.menu .el-menu-item {
  position: relative;
  height: 44px;
  line-height: 44px;
  padding: 0 12px !important;
  margin-bottom: 4px;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 500;
  color: #475569;
  transition: background-color 0.18s ease, color 0.18s ease;
}
.menu .el-menu-item .el-icon {
  font-size: 17px;
  margin-right: 10px;
  width: 17px;
}
.menu .el-menu-item:hover { background: #f3f7fd; color: #1e293b; }
.menu .el-menu-item.is-active {
  background: linear-gradient(90deg, #e8f0ff 0%, #f4f8ff 100%);
  color: #1d4ed8;
  font-weight: 600;
  box-shadow: inset 0 0 0 1px #dbe7fc;
}
.menu .el-menu-item.is-active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 12px;
  width: 3px;
  border-radius: 999px;
  background: #2563eb;
}
.menu-group-title {
  margin: 16px 0 6px;
  padding: 0 12px;
  font-size: 11px;
  letter-spacing: 1.5px;
  color: var(--c-text-3);
  font-weight: 600;
}
</style>
