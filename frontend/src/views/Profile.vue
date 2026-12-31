<template>
  <div class="profile-page">
    <el-card class="page-card">
      <template #header>
        <div class="profile-head">
          <span>个人中心</span>
          <div class="profile-user" v-if="store.user">
            <span class="profile-avatar">{{ (store.user?.nickname || store.user?.username || 'U').slice(0, 1).toUpperCase() }}</span>
            <div class="profile-user-text">
              <span class="profile-user-name">{{ store.user?.nickname || store.user?.username }}</span>
              <span class="profile-user-role">{{ store.isAdmin ? '管理员' : '普通用户' }}</span>
            </div>
          </div>
        </div>
      </template>
      <el-tabs v-model="tab" class="profile-tabs">
        <el-tab-pane label="我的意向" name="intent">
          <template v-if="intent">
            <el-descriptions :column="isNarrow ? 1 : 2" border>
              <el-descriptions-item label="目标专业">{{ [intent.majorCode, intent.majorName].filter(Boolean).join(' ') || '—' }}</el-descriptions-item>
              <el-descriptions-item label="预估初试成绩">{{ intent.predictScore }} 分</el-descriptions-item>
              <el-descriptions-item label="本科院校">{{ intent.undergradSchool || '未填写' }}</el-descriptions-item>
              <el-descriptions-item label="目标地区">{{ intent.targetRegion || '不限' }}</el-descriptions-item>
              <el-descriptions-item label="期望层次">{{ intent.preferLevel || '不限' }}</el-descriptions-item>
              <el-descriptions-item label="期望初试科目">{{ intent.expectExam || '不限' }}</el-descriptions-item>
            </el-descriptions>
            <div class="intent-actions">
              <el-button class="mt16" type="primary" plain @click="router.push('/intent')">修改意向</el-button>
            </div>
          </template>
          <el-empty v-else description="尚未填写报考意向" />
        </el-tab-pane>

        <el-tab-pane :label="`我的收藏（${favorites.length}）`" name="fav">
          <el-table :data="favorites" style="width: 100%">
            <el-table-column prop="name" label="院校" min-width="160">
              <template #default="{ row }">
                <el-link type="primary" @click="router.push(`/schools/${row.schoolId}`)">{{ row.name }}</el-link>
              </template>
            </el-table-column>
            <el-table-column prop="province" label="地区" width="120" />
            <el-table-column prop="level" label="层次" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="row.level === '985' ? 'danger' : row.level === '211' ? 'warning' : 'info'">{{ row.level }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="time" label="收藏时间" width="180">
              <template #default="{ row }"><span class="time-text">{{ fmtTime(row.time) }}</span></template>
            </el-table-column>
            <el-table-column label="操作" width="120">
              <template #default="{ row }">
                <el-button size="small" type="danger" plain @click="cancelFav(row)">取消收藏</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane :label="`浏览历史（${history.length}）`" name="history">
          <el-table :data="history" style="width: 100%">
            <el-table-column prop="name" label="院校" min-width="160">
              <template #default="{ row }">
                <el-link type="primary" @click="router.push(`/schools/${row.schoolId}`)">{{ row.name }}</el-link>
              </template>
            </el-table-column>
            <el-table-column prop="province" label="地区" width="120" />
            <el-table-column prop="level" label="层次" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="row.level === '985' ? 'danger' : row.level === '211' ? 'warning' : 'info'">{{ row.level }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="time" label="浏览时间" width="180">
              <template #default="{ row }"><span class="time-text">{{ fmtTime(row.time) }}</span></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane :label="`推荐历史（${recHistory.length}）`" name="rec">
          <el-alert type="info" :closable="false" class="mb12"
            title="展示最近生成的推荐记录及当时的推荐依据（系统仅保留最近 200 条）" />
          <el-table :data="recHistory" style="width: 100%">
            <el-table-column type="expand">
              <template #default="{ row }">
                <ul class="reason-list">
                  <li v-for="(r, i) in row.reasons" :key="i">{{ r }}</li>
                </ul>
              </template>
            </el-table-column>
            <el-table-column prop="schoolName" label="院校" min-width="160">
              <template #default="{ row }">
                <el-link v-if="row.schoolId" type="primary" @click="router.push(`/schools/${row.schoolId}`)">
                  {{ row.schoolName }}
                </el-link>
                <span v-else>{{ row.schoolName }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="province" label="地区" width="100" />
            <el-table-column prop="level" label="层次" width="90" />
            <el-table-column label="综合评分" width="110">
              <template #default="{ row }"><span class="score-text">{{ row.score?.toFixed(3) }}</span></template>
            </el-table-column>
            <el-table-column prop="time" label="生成时间" width="180">
              <template #default="{ row }"><span class="time-text">{{ fmtTime(row.time) }}</span></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="账号设置" name="account">
          <div class="account-grid">
            <el-card shadow="never" header="基本信息" class="sub-card">
              <el-form :model="profileForm" label-width="84px">
                <el-form-item label="用户名">
                  <el-input :model-value="store.user?.username" disabled />
                </el-form-item>
                <el-form-item label="角色">
                  <el-tag :type="store.isAdmin ? 'danger' : 'info'" size="small">
                    {{ store.isAdmin ? '管理员' : '普通用户' }}
                  </el-tag>
                </el-form-item>
                <el-form-item label="昵称">
                  <el-input v-model="profileForm.nickname" maxlength="20" show-word-limit placeholder="请输入昵称" />
                </el-form-item>
                <el-form-item>
                  <el-button type="primary" :loading="savingProfile" @click="saveProfile">保存昵称</el-button>
                </el-form-item>
              </el-form>
            </el-card>
            <el-card shadow="never" header="修改密码" class="sub-card">
              <el-form :model="pwdForm" label-width="84px">
                <el-form-item label="原密码">
                  <el-input v-model="pwdForm.oldPassword" type="password" show-password placeholder="请输入原密码" />
                </el-form-item>
                <el-form-item label="新密码">
                  <el-input v-model="pwdForm.newPassword" type="password" show-password
                    placeholder="8-30 位，需同时包含字母与数字" />
                </el-form-item>
                <el-form-item label="确认密码">
                  <el-input v-model="pwdForm.confirm" type="password" show-password placeholder="请再次输入新密码" />
                </el-form-item>
                <el-form-item>
                  <el-button type="primary" :loading="savingPwd" @click="savePassword">修改密码</el-button>
                </el-form-item>
              </el-form>
            </el-card>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../api'
import { useIsNarrow } from '../composables/useIsNarrow'

const isNarrow = useIsNarrow()
import { useUserStore } from '../store/user'

const router = useRouter()
const store = useUserStore()
const tab = ref('intent')
const intent = ref(null)
const favorites = ref([])
const history = ref([])
const recHistory = ref([])
const savingProfile = ref(false)
const savingPwd = ref(false)
const profileForm = reactive({ nickname: store.user?.nickname || '' })
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirm: '' })

function fmtTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 16) : '—'
}

async function load() {
  intent.value = await request.get('/intent')
  favorites.value = await request.get('/behavior/favorites')
  history.value = await request.get('/behavior/history', { params: { limit: 50 } })
  recHistory.value = await request.get('/recommend/history', { params: { limit: 50 } })
}

async function cancelFav(row) {
  await request.post(`/behavior/favorite/${row.schoolId}`)
  ElMessage.success('已取消收藏')
  favorites.value = await request.get('/behavior/favorites')
}

async function saveProfile() {
  if (!profileForm.nickname.trim()) {
    ElMessage.warning('昵称不能为空')
    return
  }
  savingProfile.value = true
  try {
    const user = await request.put('/auth/profile', { nickname: profileForm.nickname.trim() })
    store.setUser(user)
    ElMessage.success('昵称已更新')
  } finally {
    savingProfile.value = false
  }
}

async function savePassword() {
  if (!pwdForm.oldPassword || !pwdForm.newPassword) {
    ElMessage.warning('请填写原密码与新密码')
    return
  }
  if (pwdForm.newPassword !== pwdForm.confirm) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  savingPwd.value = true
  try {
    await request.put('/auth/password', {
      oldPassword: pwdForm.oldPassword,
      newPassword: pwdForm.newPassword
    })
    ElMessage.success('密码已修改，下次登录请使用新密码')
    Object.assign(pwdForm, { oldPassword: '', newPassword: '', confirm: '' })
  } finally {
    savingPwd.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.profile-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.profile-user { display: flex; align-items: center; gap: 10px; }
.profile-avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #60a5fa, #1d4ed8);
}
.profile-user-text { display: flex; flex-direction: column; line-height: 1.3; }
.profile-user-name { font-size: 13px; font-weight: 600; color: var(--c-ink); }
.profile-user-role { font-size: 11.5px; color: var(--c-text-3); font-weight: 400; }
.profile-tabs :deep(.el-tabs__header) { margin-bottom: 18px; }
.time-text { color: var(--c-text-2); font-variant-numeric: tabular-nums; }
.score-text { font-weight: 600; color: #1d4ed8; font-variant-numeric: tabular-nums; }
.reason-list { margin: 0; padding: 6px 20px 6px 36px; line-height: 1.9; font-size: 13px; color: #475569; }
.intent-actions { display: flex; }
.account-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18px;
  align-items: start;
}
.sub-card {
  border-radius: var(--radius-md) !important;
  box-shadow: none !important;
  background: #fbfcfe !important;
}
.sub-card :deep(.el-card__header) {
  padding: 12px 18px !important;
  font-size: 14px;
  background: #f8fafc;
}
.sub-card :deep(.el-card__body) { padding: 18px 18px 4px !important; }

@media (max-width: 960px) {
  .account-grid { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 640px) {
  .profile-user { display: none; }
}
</style>
