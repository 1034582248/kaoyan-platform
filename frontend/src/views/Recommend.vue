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

      <div v-if="hasIntent" class="score-panel">
        <span class="sp-label">我的预估总分</span>
        <el-input-number v-model="scoreInput" :min="100" :max="700" :step="5" controls-position="right"
          class="sp-input" @keyup.enter="applyScore" />
        <el-button type="primary" :loading="loading" @click="applyScore">按此分数重新计算</el-button>
        <span class="sp-hint">
          概率口径：近三年复试线按 0.5/0.3/0.2 加权，再按报录比修正；<b>≥80% 保</b>、<b>60%~79% 稳</b>、<b>&lt;60% 冲</b>。
          扩招/缩招徽标按近三年实际录取人数变化标注（≥+5% 扩招、≤-5% 缩招），详见每条推荐依据。
          此处分数仅用于即时试算，不会保存到报考意向。
        </span>
      </div>

      <el-empty v-if="!loading && items.length === 0 && hasIntent" description="暂无匹配的推荐结果，请调整意向条件" />

      <div v-loading="loading" class="rec-list">
        <template v-for="grp in groups" :key="grp.key">
          <div v-if="grp.items.length" class="tier-section">
            <div class="tier-head" :class="grp.key">
              <span class="tier-badge">{{ grp.label }}</span>
              <span class="tier-title">{{ grp.title }}（{{ grp.items.length }} 所）</span>
              <span class="tier-desc">{{ grp.desc }}</span>
            </div>
            <el-card v-for="(item, index) in grp.items" :key="item.schoolId" class="rec-card" shadow="hover">
              <div class="rec-head">
                <div class="rank" :class="grp.key">{{ index + 1 }}</div>
                <div class="rec-title">
                  <div class="title-row">
                    <el-link type="primary" class="school-name" @click="router.push(`/schools/${item.schoolId}`)">
                      {{ item.schoolName }}
                    </el-link>
                    <el-tag size="small" :type="item.level === '985' ? 'danger' : item.level === '211' ? 'warning' : 'info'">{{ item.level }}</el-tag>
                    <el-tag v-if="item.enrollTrend" size="small" effect="plain" class="trend-tag"
                      :type="trendTagType(item.enrollTrend)">{{ trendLabel(item) }}</el-tag>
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
                <div class="score-box" :class="grp.key">
                  <div class="prob">{{ item.admitProb != null ? item.admitProb + '%' : '—' }}</div>
                  <div class="prob-label">录取概率{{ item.tier ? '（' + item.tier + '）' : '' }}</div>
                  <div class="score-sub">综合评分 {{ item.score.toFixed(3) }}</div>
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
        </template>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../api'

const router = useRouter()
const items = ref([])
const intent = ref(null)
const hasIntent = ref(false)
const loading = ref(false)
const degraded = ref(false)
const scoreInput = ref(null)

const SCORE_KEY = 'recommendScore'

/** 按录取梯度分组：冲（<60%）/ 稳（60%~79%）/ 保（≥80%）/ 数据不足（无复试线） */
const groups = computed(() => {
  const chong = [], wen = [], bao = [], nodata = []
  for (const it of items.value) {
    if (it.tier === '冲') chong.push(it)
    else if (it.tier === '稳') wen.push(it)
    else if (it.tier === '保') bao.push(it)
    else nodata.push(it)
  }
  return [
    { key: 'bao', label: '保', title: '保底院校', desc: '录取概率 ≥ 80%，作为兜底选择', items: bao },
    { key: 'wen', label: '稳', title: '稳妥院校', desc: '录取概率 60%~79%，与实力匹配', items: wen },
    { key: 'chong', label: '冲', title: '冲刺院校', desc: '录取概率 < 60%，有一定风险但值得争取', items: chong },
    { key: 'nodata', label: '?', title: '数据不足', desc: '暂无复试线数据，无法估算录取概率', items: nodata }
  ]
})

function displayRegion(item) {
  const p = item.province ? String(item.province).trim() : ''
  const c = item.city ? String(item.city).trim() : ''
  return [p, p && c && p === c ? '' : c].filter(Boolean).join(' ')
}

function trendTagType(trend) {
  return trend === '扩招' ? 'success' : trend === '缩招' ? 'danger' : 'info'
}

function trendLabel(item) {
  const g = item.enrollGrowth != null
    ? (item.enrollGrowth > 0 ? '+' : '') + item.enrollGrowth.toFixed(1) + '%'
    : ''
  return item.enrollTrend + (g ? ' ' + g : '')
}

function metaOf(item) {
  const parts = [
    `TOPSIS 贴近度 ${item.topsisScore.toFixed(3)}`,
    item.cfScore > 0 ? `协同过滤因子 ${item.cfScore.toFixed(3)}` : '',
    item.weightedLine != null ? `加权复试线 ${item.weightedLine} 分` : '',
    item.avgRatio ? `平均报录比 ${item.avgRatio.toFixed(1)}:1` : ''
  ].filter(Boolean)
  return parts.join(' · ')
}

async function loadIntent() {
  intent.value = await request.get('/intent')
  hasIntent.value = !!intent.value
}

/** 分数输入优先取本地记忆，其次报考意向中的预估分 */
function initScoreInput() {
  const saved = localStorage.getItem(SCORE_KEY)
  if (saved && Number(saved) > 0) {
    scoreInput.value = Number(saved)
  } else if (intent.value?.predictScore) {
    scoreInput.value = intent.value.predictScore
  }
}

function applyScore() {
  if (!scoreInput.value || scoreInput.value <= 0) {
    ElMessage.warning('请先输入预估总分（100~700）')
    return
  }
  localStorage.setItem(SCORE_KEY, String(scoreInput.value))
  generate()
}

async function generate() {
  loading.value = true
  try {
    const params = scoreInput.value && scoreInput.value > 0 ? { score: scoreInput.value } : {}
    const data = await request.post('/recommend', null, { params })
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
  initScoreInput()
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
.tier-section { display: flex; flex-direction: column; gap: 12px; }
.tier-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 6px;
  padding: 10px 14px;
  border-radius: var(--radius-md);
  border: 1px solid var(--c-border);
  background: #f7f9fc;
}
.tier-badge {
  width: 26px;
  height: 26px;
  border-radius: 8px;
  color: #fff;
  font-weight: 700;
  font-size: 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.tier-title { font-weight: 700; font-size: 14px; color: var(--c-ink); }
.tier-desc { font-size: 12.5px; color: var(--c-text-3); }
.tier-head.chong .tier-badge { background: linear-gradient(135deg, #f87171, #dc2626); }
.tier-head.chong .tier-title { color: #b91c1c; }
.tier-head.wen .tier-badge { background: linear-gradient(135deg, #fbbf24, #d97706); }
.tier-head.wen .tier-title { color: #92400e; }
.tier-head.bao .tier-badge { background: linear-gradient(135deg, #34d399, #059669); }
.tier-head.bao .tier-title { color: #047857; }
.tier-head.nodata .tier-badge { background: linear-gradient(135deg, #94a3b8, #64748b); }
.score-panel {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 16px;
  margin-bottom: 16px;
  border-radius: var(--radius-md);
  border: 1px solid var(--c-border);
  background: linear-gradient(180deg, #f0f6ff, #f7f9fc);
}
.sp-label { font-size: 13.5px; font-weight: 600; color: var(--c-ink); flex-shrink: 0; }
.sp-input { width: 130px; }
.sp-hint { font-size: 12px; color: var(--c-text-3); line-height: 1.6; flex: 1; min-width: 260px; }
.sp-hint b { color: #1d4ed8; }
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
.rank.chong { background: linear-gradient(135deg, #fecaca, #ef4444); color: #7f1d1d; }
.rank.wen { background: linear-gradient(135deg, #fde68a, #f59e0b); color: #78350f; }
.rank.bao { background: linear-gradient(135deg, #a7f3d0, #10b981); color: #064e3b; }
.rank.nodata { background: linear-gradient(135deg, #e2e8f0, #94a3b8); color: #334155; }
.rec-title { flex: 1; min-width: 0; }
.title-row { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.school-name { font-size: 16.5px; font-weight: 700; }
.trend-tag { font-weight: 600; flex-shrink: 0; }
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
  min-width: 96px;
  flex-shrink: 0;
  padding-left: 16px;
  border-left: 1px dashed var(--c-border);
}
.prob {
  font-size: 24px;
  font-weight: 700;
  line-height: 1.15;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.3px;
  color: #1d4ed8;
}
.score-box.chong .prob { color: #dc2626; }
.score-box.wen .prob { color: #d97706; }
.score-box.bao .prob { color: #059669; }
.score-box.nodata .prob { color: #64748b; }
.prob-label { font-size: 12px; color: var(--c-text-2); margin-top: 3px; }
.score-sub {
  font-size: 11.5px;
  color: var(--c-text-3);
  margin-top: 4px;
  padding-top: 4px;
  border-top: 1px dashed var(--c-border);
}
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
