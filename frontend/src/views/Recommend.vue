<template>
  <div class="recommend-page">
    <el-card class="page-card">
      <template #header>
        <div class="head">
          <span class="head-title">院校智能推荐 · 推荐依据可解释</span>
          <div class="head-actions">
            <el-button @click="router.push('/intent')">调整报考意向</el-button>
            <el-button type="primary" :loading="loading" @click="generate">生成 / 刷新推荐</el-button>
          </div>
        </div>
      </template>

      <el-alert v-if="!hasIntent" type="warning" :closable="false"
        title="尚未填写报考意向，请先填写目标专业与预估初试成绩" class="mb16" />
      <el-alert v-if="hasIntent" type="info" :closable="false" class="mb16 intent-bar">
        <template #title>
          <span class="intent-label">推荐口径</span>
          目标专业 {{ intent?.majorCode }}，预估成绩 {{ intent?.predictScore }} 分
          <template v-if="intent?.targetRegion">，目标地区 {{ intent.targetRegion }}</template>
          <template v-if="intent?.preferLevel">，期望层次 {{ intent.preferLevel }}</template>
        </template>
      </el-alert>

      <el-alert v-if="degraded" type="warning" :closable="false" class="mb16" show-icon
        title="推荐服务繁忙，已降级返回热门院校榜单（稍后可点击“生成 / 刷新推荐”重试）" />
      <el-empty v-if="!loading && items.length === 0 && hasIntent" description="暂无匹配的推荐结果，请调整意向条件" />

      <div v-loading="loading" class="rec-list">
        <el-card v-for="(item, index) in items" :key="item.schoolId" class="rec-card" shadow="hover">
          <div class="rec-head">
            <div class="rank" :class="{ gold: index === 0, silver: index === 1, bronze: index === 2 }">{{ index + 1 }}</div>
            <div class="rec-title">
              <div class="title-row">
                <el-link type="primary" class="school-name" @click="router.push(`/schools/${item.schoolId}`)">
                  {{ item.schoolName }}
                </el-link>
                <el-tag size="small" :type="item.level === '985' ? 'danger' : item.level === '211' ? 'warning' : 'info'">{{ item.level }}</el-tag>
                <el-tag v-if="item.degraded" size="small" type="warning">降级结果</el-tag>
                <span class="text-secondary region">{{ displayRegion(item) }}</span>
              </div>
              <div class="rec-meta">
                <div class="meta-item">
                  <span class="meta-label">招生专业</span>
                  <span class="meta-value">{{ item.majorCode }} {{ item.majorName }}</span>
                </div>
                <div class="meta-item">
                  <span class="meta-label">初试科目</span>
                  <span class="meta-value">{{ item.initialExam }}</span>
                </div>
                <div class="meta-item">
                  <span class="meta-label">复试科目</span>
                  <span class="meta-value">{{ item.retestExam }}</span>
                </div>
                <div class="meta-item">
                  <span class="meta-label">拟招人数</span>
                  <span class="meta-value">{{ item.planNum }} 人</span>
                </div>
              </div>
            </div>
            <div class="score-box">
              <div class="score">{{ item.score.toFixed(3) }}</div>
              <div class="score-label">综合评分</div>
            </div>
          </div>
          <div class="reasons">
            <div class="reasons-title">推荐依据</div>
            <ul>
              <li v-for="(r, i) in item.reasons" :key="i">{{ r }}</li>
            </ul>
            <div class="text-secondary reasons-meta">{{ metaOf(item) }}</div>
          </div>
          <div class="rec-actions">
            <el-button size="small" @click="router.push(`/schools/${item.schoolId}`)">查看详情</el-button>
            <el-button size="small" @click="quickFav(item)">收藏</el-button>
            <el-button size="small" @click="quickCompare(item)">加入对比</el-button>
          </div>
        </el-card>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../api'

const router = useRouter()
const items = ref([])
const intent = ref(null)
const hasIntent = ref(false)
const loading = ref(false)
const degraded = ref(false)

function displayRegion(item) {
  const p = item.province ? String(item.province).trim() : ''
  const c = item.city ? String(item.city).trim() : ''
  return [p, p && c && p === c ? '' : c].filter(Boolean).join(' ')
}

function metaOf(item) {
  const parts = [
    `TOPSIS 贴近度 ${item.topsisScore.toFixed(3)}`,
    item.cfScore > 0 ? `协同过滤因子 ${item.cfScore.toFixed(3)}` : '',
    item.avgScoreLine != null ? `近三年均分线 ${item.avgScoreLine} 分` : '',
    item.avgRatio ? `平均报录比 ${item.avgRatio.toFixed(1)}:1` : ''
  ].filter(Boolean)
  return parts.join(' · ')
}

async function loadIntent() {
  intent.value = await request.get('/intent')
  hasIntent.value = !!intent.value
}

async function generate() {
  loading.value = true
  try {
    const data = await request.post('/recommend')
    items.value = data
    degraded.value = data.some(x => x.degraded)
    if (data.length === 0) {
      ElMessage.info('暂无匹配的推荐结果')
    }
  } finally {
    loading.value = false
  }
}

async function quickFav(item) {
  const data = await request.post(`/behavior/favorite/${item.schoolId}`)
  ElMessage.success(data.favorited ? '已收藏' : '已取消收藏')
}

function quickCompare(item) {
  const list = JSON.parse(localStorage.getItem('compareList') || '[]')
  if (!list.includes(item.schoolId) && list.length < 4) {
    list.push(item.schoolId)
    localStorage.setItem('compareList', JSON.stringify(list))
    ElMessage.success('已加入对比清单')
  } else {
    ElMessage.info(list.length >= 4 ? '对比清单最多 4 所' : '已在对比清单中')
  }
}

onMounted(async () => {
  await loadIntent()
  if (hasIntent.value) {
    await generate()
  }
})
</script>

<style scoped>
.head { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.head-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--c-ink);
  display: inline-flex;
  align-items: center;
}
.head-title::before {
  content: '';
  display: inline-block;
  width: 4px;
  height: 14px;
  border-radius: 999px;
  margin-right: 10px;
  background: linear-gradient(180deg, #60a5fa, #1d4ed8);
}
.head-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.intent-label {
  display: inline-block;
  margin-right: 8px;
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  color: #1d4ed8;
  background: #e0ecff;
}
.rec-list { display: flex; flex-direction: column; gap: 14px; }
.rec-card {
  position: relative;
  border-left: none;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04), 0 8px 22px -18px rgba(15, 23, 42, 0.28);
  transition: transform 0.18s ease, box-shadow 0.18s ease, border-color 0.18s ease;
}
.rec-card::before {
  content: '';
  position: absolute;
  left: 0;
  top: 16px;
  bottom: 16px;
  width: 4px;
  border-radius: 0 4px 4px 0;
  background: linear-gradient(180deg, #93c5fd, #2563eb);
}
.rec-card:hover {
  transform: translateY(-1px);
  box-shadow: var(--shadow-hover);
}
.rec-card :deep(.el-card__body) { padding: 18px 22px !important; }
.rec-head { display: flex; align-items: flex-start; gap: 14px; }
.rank {
  width: 38px;
  height: 38px;
  border-radius: 12px;
  background: #eef4ff;
  color: #1d4ed8;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  font-size: 16px;
  flex-shrink: 0;
  font-variant-numeric: tabular-nums;
}
.rank.gold { background: linear-gradient(135deg, #fde68a, #f59e0b); color: #78350f; box-shadow: 0 8px 16px -10px rgba(245, 158, 11, 0.9); }
.rank.silver { background: linear-gradient(135deg, #e2e8f0, #94a3b8); color: #334155; }
.rank.bronze { background: linear-gradient(135deg, #fed7aa, #d97706); color: #7c2d12; }
.rec-title { flex: 1; min-width: 0; }
.title-row { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.school-name { font-size: 16.5px; font-weight: 700; }
.region { font-size: 12.5px; }
.rec-meta {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px 18px;
  margin-top: 12px;
}
.meta-item { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.meta-label { font-size: 11.5px; color: var(--c-text-3); letter-spacing: 0.3px; }
.meta-value { font-size: 13px; color: var(--c-text); line-height: 1.5; word-break: break-word; }
.score-box {
  text-align: center;
  min-width: 86px;
  flex-shrink: 0;
  padding-left: 16px;
  border-left: 1px dashed var(--c-border);
}
.score {
  font-size: 24px;
  font-weight: 700;
  line-height: 1.15;
  color: #1d4ed8;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.3px;
}
.score-label { font-size: 12px; color: var(--c-text-2); margin-top: 3px; }
.reasons {
  background: #f7f9fc;
  border: 1px solid #eef2f8;
  border-radius: var(--radius-md);
  padding: 12px 16px 11px;
  margin-top: 14px;
}
.reasons-title {
  font-weight: 600;
  font-size: 13px;
  color: #1e3a8a;
  margin-bottom: 6px;
  display: flex;
  align-items: center;
  gap: 6px;
}
.reasons-title::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #2563eb;
}
.reasons ul { padding-left: 18px; }
.reasons li { line-height: 1.9; font-size: 13px; color: #475569; }
.reasons-meta { margin-top: 6px; font-size: 12px; color: var(--c-text-3); }
.rec-actions { margin-top: 12px; display: flex; justify-content: flex-end; gap: 8px; }
.rec-actions .el-button { margin-left: 0; }

@media (max-width: 1100px) {
  .rec-meta { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 640px) {
  .rec-head { flex-wrap: wrap; gap: 10px; }
  .score-box {
    width: 100%;
    display: flex;
    align-items: baseline;
    justify-content: flex-start;
    gap: 8px;
    padding-left: 52px;
    border-left: none;
    text-align: left;
  }
  .rec-meta { grid-template-columns: minmax(0, 1fr); gap: 8px; }
  .rec-actions { justify-content: flex-start; flex-wrap: wrap; }
  .rec-card::before { top: 12px; bottom: 12px; }
}
</style>
