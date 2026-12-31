<template>
  <div v-if="detail" class="detail-page">
    <el-card class="page-card school-hero">
      <div class="school-head">
        <div class="school-main">
          <h2 class="school-name">
            {{ detail.school.name }}
            <el-tag :type="detail.school.level === '985' ? 'danger' : detail.school.level === '211' ? 'warning' : 'info'" class="school-level">
              {{ detail.school.level }}
            </el-tag>
            <el-tag v-if="detail.school.disciplineEval" type="warning" effect="plain" class="school-level">计算机学科评估 {{ detail.school.disciplineEval }}</el-tag>
          </h2>
          <p class="text-secondary school-sub">{{ subtitle }}</p>
          <div v-if="detail.school.officialSite || detail.school.admissionSite" class="school-links">
            <el-link v-if="detail.school.officialSite" :href="detail.school.officialSite" target="_blank" type="primary" class="school-link">
              <el-icon class="link-icon"><Link /></el-icon>学校官网
            </el-link>
            <el-link v-if="detail.school.admissionSite" :href="detail.school.admissionSite" target="_blank" type="primary" class="school-link">
              <el-icon class="link-icon"><Link /></el-icon>招生简章入口
            </el-link>
          </div>
        </div>
        <div class="school-actions">
          <el-button type="primary" plain :loading="reportLoading" @click="exportReport">导出择校报告</el-button>
          <el-button :type="detail.favorited ? 'warning' : 'default'" @click="toggleFav">
            {{ detail.favorited ? '★ 已收藏' : '☆ 收藏' }}
          </el-button>
          <el-button @click="addCompare">加入对比</el-button>
        </div>
      </div>
    </el-card>

    <div class="detail-grid">
      <el-card class="page-card">
        <template #header><span>历年录取数据</span></template>
        <el-empty v-if="!detail.enrollments.length" description="暂无招生与录取数据" :image-size="80" />
        <el-tabs v-else v-model="activeTab" class="enroll-tabs">
          <el-tab-pane v-for="e in detail.enrollments" :key="e.id"
            :label="e.year + ' ' + e.majorCode" :name="String(e.id)">
            <div class="enroll-summary">
              <el-descriptions :column="isNarrow ? 1 : 2" border size="small">
                <el-descriptions-item label="招生年度">{{ e.year }}</el-descriptions-item>
                <el-descriptions-item label="专业代码">{{ e.majorCode }}</el-descriptions-item>
                <el-descriptions-item label="专业名称">{{ e.majorName }}</el-descriptions-item>
                <el-descriptions-item label="拟招生人数">{{ e.planNum }} 人</el-descriptions-item>
                <el-descriptions-item label="初试科目">{{ e.initialExam }}</el-descriptions-item>
                <el-descriptions-item label="复试科目">
                  {{ e.retestExam }}
                  <el-tooltip :content="e.retestNote" placement="top">
                    <el-tag size="small" type="warning" class="note-tag">考纲说明</el-tag>
                  </el-tooltip>
                </el-descriptions-item>
                <el-descriptions-item label="学费">{{ e.tuition ? e.tuition + ' 元/年' : '—' }}</el-descriptions-item>
                <el-descriptions-item label="近三年均分线">{{ e.avgScoreLine ? e.avgScoreLine + ' 分' : '—' }}</el-descriptions-item>
                <el-descriptions-item label="数据来源" :span="isNarrow ? 1 : 2">{{ e.dataSource || '—' }}</el-descriptions-item>
              </el-descriptions>
            </div>
            <el-table :data="e.admissions" size="small" border class="mt16 adm-table">
              <el-table-column prop="year" label="年份" width="70" align="center" />
              <el-table-column prop="scoreLine" label="复试线" width="80" align="center">
                <template #default="{ row }">{{ row.scoreLine ?? '—' }}</template>
              </el-table-column>
              <el-table-column prop="politicsLine" label="政治" width="70" align="center" />
              <el-table-column prop="englishLine" label="英语" width="70" align="center" />
              <el-table-column prop="majorLine" label="专业课" width="80" align="center" />
              <el-table-column prop="applyNum" label="报考人数" width="90" align="center" />
              <el-table-column prop="actualNum" label="录取人数" width="90" align="center" />
              <el-table-column label="报录比" align="center">
                <template #default="{ row }">{{ row.actualNum ? (row.applyNum / row.actualNum).toFixed(1) + ':1' : '—' }}</template>
              </el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </el-card>

      <el-card class="page-card chart-card">
        <template #header><span>复试分数线趋势（近三年）</span></template>
        <el-empty v-if="!currentAdmissions.length" :description="detail.enrollments.length ? '暂无分数线数据（自划线院校分数线以学校公布为准）' : '暂无分数线趋势数据'" :image-size="80" />
        <div v-else ref="chartRef" class="chart-box"></div>
      </el-card>
    </div>
  </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref, watch, nextTick, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Link } from '@element-plus/icons-vue'
import * as echarts from 'echarts'
import request from '../api'
import { useIsNarrow } from '../composables/useIsNarrow'

const isNarrow = useIsNarrow()

const route = useRoute()
const router = useRouter()
const detail = ref(null)
const activeTab = ref('')
const chartRef = ref()
let chart = null

function dedupeRegion(province, city) {
  const p = province ? String(province).trim() : ''
  const c = city ? String(city).trim() : ''
  return [p, p && c && p === c ? '' : c].filter(Boolean).join(' ')
}

const subtitle = computed(() => {
  const s = detail.value?.school
  if (!s) return ''
  const region = dedupeRegion(s.province, s.city)
  const parts = [region, s.type].filter(Boolean)
  return [parts.join(' · '), s.description].filter(Boolean).join(' · ')
})

const currentEnrollment = computed(() => {
  if (!detail.value) return null
  return detail.value.enrollments.find(e => String(e.id) === activeTab.value) || detail.value.enrollments[0]
})

const currentAdmissions = computed(() => currentEnrollment.value?.admissions || [])

async function load() {
  detail.value = await request.get(`/schools/${route.params.id}`)
  activeTab.value = detail.value.enrollments.length ? String(detail.value.enrollments[0].id) : ''
  await nextTick()
  renderChart()
}

function renderChart() {
  if (!currentEnrollment.value) {
    if (chart) {
      chart.dispose()
      chart = null
    }
    return
  }
  if (!chartRef.value) {
    if (chart) { chart.dispose(); chart = null }
    return
  }
  chart = chart || echarts.init(chartRef.value)
  const e = currentEnrollment.value
  const years = e.admissions.map(a => a.year)
  const lines = e.admissions.map(a => a.scoreLine)
  const applies = e.admissions.map(a => a.applyNum)
  const actuals = e.admissions.map(a => a.actualNum)
  chart.setOption({
    tooltip: {
      trigger: 'axis',
      backgroundColor: '#ffffff',
      borderColor: '#e6ecf4',
      borderWidth: 1,
      padding: [10, 12],
      textStyle: { color: '#334155', fontSize: 12 },
      extraCssText: 'border-radius:10px;box-shadow:0 12px 28px -14px rgba(15,23,42,.35);'
    },
    legend: {
      data: ['复试分数线', '报考人数', '录取人数'],
      top: 0,
      icon: 'roundRect',
      itemWidth: 12,
      itemHeight: 8,
      itemGap: 16,
      textStyle: { color: '#64748b', fontSize: 12 }
    },
    grid: { left: 50, right: 50, top: 44, bottom: 28 },
    xAxis: {
      type: 'category',
      data: years,
      axisLine: { lineStyle: { color: '#e2e8f0' } },
      axisTick: { show: false },
      axisLabel: { color: '#64748b' }
    },
    yAxis: [
      {
        type: 'value',
        name: '分数',
        nameTextStyle: { color: '#94a3b8', padding: [0, 0, 4, 0] },
        min: v => Math.floor((v.min - 20) / 10) * 10,
        axisLabel: { color: '#64748b' },
        splitLine: { lineStyle: { color: '#f1f5f9' } }
      },
      {
        type: 'value',
        name: '人数',
        nameTextStyle: { color: '#94a3b8', padding: [0, 0, 4, 0] },
        axisLabel: { color: '#64748b' },
        splitLine: { lineStyle: { color: '#f1f5f9', type: 'dashed' } }
      }
    ],
    series: [
      {
        name: '复试分数线', type: 'line', data: lines, smooth: true,
        symbol: 'circle', symbolSize: 7,
        lineStyle: { width: 2.5, color: '#ef4444' },
        itemStyle: { color: '#ef4444', borderColor: '#fff', borderWidth: 2 }
      },
      {
        name: '报考人数', type: 'bar', yAxisIndex: 1, data: applies,
        barMaxWidth: 26,
        itemStyle: { color: '#60a5fa', opacity: 0.55, borderRadius: [5, 5, 0, 0] }
      },
      {
        name: '录取人数', type: 'bar', yAxisIndex: 1, data: actuals,
        barMaxWidth: 26,
        itemStyle: { color: '#34d399', opacity: 0.75, borderRadius: [5, 5, 0, 0] }
      }
    ]
  })
}

async function toggleFav() {
  const data = await request.post(`/behavior/favorite/${route.params.id}`)
  detail.value.favorited = data.favorited
  ElMessage.success(data.favorited ? '已收藏' : '已取消收藏')
}

const reportLoading = ref(false)
async function exportReport() {
  reportLoading.value = true
  try {
    // 推荐页填写过预估分则带上，报告内自动输出加权复试线 / 录取概率 / 冲稳保梯度
    const saved = Number(localStorage.getItem('recommendScore'))
    const params = saved > 0 ? { score: saved } : {}
    const blob = await request.get(`/schools/${route.params.id}/report`, { params, responseType: 'blob' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `${detail.value.school.name}择校报告.docx`
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success(saved > 0 ? '报告已导出（含预估分录取概率）' : '报告已导出（如需录取概率，请先在推荐页填写预估分）')
  } finally {
    reportLoading.value = false
  }
}

function addCompare() {
  const list = JSON.parse(localStorage.getItem('compareList') || '[]')
  const id = Number(route.params.id)
  if (!list.includes(id) && list.length < 4) {
    list.push(id)
    localStorage.setItem('compareList', JSON.stringify(list))
    ElMessage.success('已加入对比清单')
  } else if (list.includes(id)) {
    ElMessage.info('已在对比清单中')
  } else {
    ElMessage.warning('对比清单最多 4 所院校')
  }
}

function handleResize() {
  if (chart) chart.resize()
}

watch(activeTab, () => renderChart())
window.addEventListener('resize', handleResize)
onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  if (chart) { chart.dispose(); chart = null }
})
onMounted(load)
</script>

<style scoped>
.detail-page { display: flex; flex-direction: column; gap: 18px; }
.school-hero {
  position: relative;
  overflow: hidden;
  background:
    radial-gradient(620px 220px at 100% 0%, rgba(219, 234, 254, 0.85), transparent 68%),
    linear-gradient(180deg, #ffffff 0%, #fbfdff 100%);
}
.school-hero::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 4px;
  background: linear-gradient(180deg, #60a5fa, #1d4ed8);
}
.school-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 20px;
}
.school-main { min-width: 0; flex: 1; }
.school-name {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 10px;
  font-size: 24px;
  font-weight: 700;
  color: var(--c-ink);
  letter-spacing: 0.5px;
  line-height: 1.35;
}
.school-level { flex-shrink: 0; }
.school-sub {
  line-height: 1.85;
  color: var(--c-text-2);
  font-size: 13px;
  max-width: 980px;
}
.school-links {
  display: flex;
  align-items: center;
  gap: 18px;
  margin-top: 10px;
  flex-wrap: wrap;
}
.school-link { font-size: 13px; font-weight: 600; }
.link-icon { margin-right: 4px; }
.school-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  flex-wrap: nowrap;
  padding-top: 4px;
}
.detail-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
.enroll-summary { margin-top: 2px; }
.note-tag { margin-left: 6px; }
.enroll-tabs :deep(.el-tabs__header) { margin-bottom: 16px; }
.enroll-tabs :deep(.el-tabs__item) { padding: 0 18px; }
.adm-table { border-radius: var(--radius-md); }
.adm-table :deep(th.el-table__cell) { background: #f8fafc; }
.chart-card :deep(.el-card__body) { padding-top: 14px !important; }
.chart-box { width: 100%; height: 320px; }

@media (max-width: 1180px) {
  .detail-grid { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 768px) {
  .school-head { flex-direction: column; gap: 14px; }
  .school-name { font-size: 20px; }
  .school-actions { width: 100%; }
  .school-actions .el-button { flex: 1; margin-left: 0; }
  .school-actions .el-button + .el-button { margin-left: 0; }
  .chart-box { height: 260px; }
  .detail-page { gap: 14px; }
}
</style>
