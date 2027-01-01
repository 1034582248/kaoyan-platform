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
            <el-tag v-for="(ev, i) in evalEntries" :key="i" type="warning" effect="plain" class="school-level">
              {{ evalTagLabel(ev) }}
            </el-tag>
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
        <template #header>
          <div class="card-head">
            <span>历年录取数据</span>
            <div class="head-tools">
              <el-select v-if="availableYears.length" v-model="selectedYear" size="small" class="year-select"
                placeholder="招生年度" @change="onYearChange">
                <el-option v-for="y in availableYears" :key="y" :label="`${y} 年度`" :value="y" />
                <el-option label="全部年度" :value="0" />
              </el-select>
              <el-input v-if="detail.enrollments.length" v-model="majorKeyword" placeholder="搜索专业代码 / 名称 / 学院"
                clearable size="small" class="major-search">
                <template #prefix><el-icon><Search /></el-icon></template>
              </el-input>
            </div>
          </div>
        </template>
        <el-alert v-if="detail.truncated" type="info" :closable="false" show-icon class="trunc-alert"
          :title="`该年度招生目录较多，当前仅展示前 ${detail.enrollments.length} 条（按专业代码升序截取）；可用页内搜索定位目标专业`" />
        <el-empty v-if="!detail.enrollments.length" description="暂无招生与录取数据" :image-size="80" />
        <template v-else>
          <el-empty v-if="!visibleGroups.length" :description="`未找到匹配「${majorKeyword}」的专业`" :image-size="72" />
          <el-tabs v-else v-model="activeGroup" class="enroll-tabs group-tabs">
            <el-tab-pane v-for="g in visibleGroups" :key="g.key"
              :label="`${g.label}（${g.items.length}）`" :name="g.key">
              <div v-if="g.items.length > 1" class="enroll-pick">
                <span class="pick-label">选择专业</span>
                <el-select :model-value="currentEnrollment ? String(currentEnrollment.id) : ''"
                  filterable placeholder="按代码 / 名称 / 学院筛选专业" class="pick-select"
                  @update:model-value="v => { selectedId = v }">
                  <el-option v-for="e in g.items" :key="e.id" :label="optionLabel(e)" :value="String(e.id)" />
                </el-select>
              </div>
              <template v-if="currentEnrollment">
                <div class="enroll-summary">
                  <el-descriptions :column="isNarrow ? 1 : 2" border size="small">
                    <el-descriptions-item label="招生年度">{{ currentEnrollment.year }}</el-descriptions-item>
                    <el-descriptions-item label="专业代码">{{ currentEnrollment.majorCode }}</el-descriptions-item>
                    <el-descriptions-item label="专业名称">{{ currentEnrollment.majorName }}</el-descriptions-item>
                    <el-descriptions-item label="门类">
                      {{ currentEnrollment.mldm ? `${currentEnrollment.mldm} ${currentEnrollment.mlmc || ''}`.trim() : EMPTY_TEXT }}
                    </el-descriptions-item>
                    <el-descriptions-item label="培养单位">{{ currentEnrollment.dwzymc || '学校未公布' }}</el-descriptions-item>
                    <el-descriptions-item label="学习方式">{{ currentEnrollment.xxfs || '全日制' }}</el-descriptions-item>
                    <el-descriptions-item label="拟招生人数">
                      {{ currentEnrollment.planNum != null ? currentEnrollment.planNum + ' 人' : EMPTY_TEXT }}
                    </el-descriptions-item>
                    <el-descriptions-item label="初试科目">{{ currentEnrollment.initialExam }}</el-descriptions-item>
                    <el-descriptions-item label="复试科目">
                      {{ currentEnrollment.retestExam }}
                      <el-tooltip :content="currentEnrollment.retestNote" placement="top">
                        <el-tag size="small" type="warning" class="note-tag">考纲说明</el-tag>
                      </el-tooltip>
                    </el-descriptions-item>
                    <el-descriptions-item label="学费">
                      <span v-if="currentEnrollment.tuition">{{ currentEnrollment.tuition }} 元/年</span>
                      <span v-else class="no-data">{{ EMPTY_TEXT }}</span>
                    </el-descriptions-item>
                    <el-descriptions-item label="近三年均分线">
                      <span v-if="currentEnrollment.avgScoreLine">{{ currentEnrollment.avgScoreLine }} 分</span>
                      <span v-else class="no-data">{{ EMPTY_TEXT }}</span>
                    </el-descriptions-item>
                    <el-descriptions-item label="数据来源" :span="isNarrow ? 1 : 2">{{ currentEnrollment.dataSource || '—' }}</el-descriptions-item>
                  </el-descriptions>
                </div>
                <el-table :data="currentEnrollment.admissions" size="small" border class="mt16 adm-table">
                  <el-table-column prop="year" label="年份" width="70" align="center" />
                  <el-table-column prop="scoreLine" label="复试线" width="106" align="center">
                    <template #default="{ row }">
                      <span v-if="row.scoreLine != null">{{ row.scoreLine }}</span>
                      <span v-else class="no-data">{{ EMPTY_TEXT }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column prop="politicsLine" label="政治" width="70" align="center">
                    <template #default="{ row }">{{ row.politicsLine ?? '—' }}</template>
                  </el-table-column>
                  <el-table-column prop="englishLine" label="英语" width="70" align="center">
                    <template #default="{ row }">{{ row.englishLine ?? '—' }}</template>
                  </el-table-column>
                  <el-table-column prop="majorLine" label="专业课" width="80" align="center">
                    <template #default="{ row }">{{ row.majorLine ?? '—' }}</template>
                  </el-table-column>
                  <el-table-column prop="applyNum" label="报考人数" width="90" align="center">
                    <template #default="{ row }">{{ row.applyNum ?? '—' }}</template>
                  </el-table-column>
                  <el-table-column prop="actualNum" label="录取人数" width="90" align="center">
                    <template #default="{ row }">{{ row.actualNum ?? '—' }}</template>
                  </el-table-column>
                  <el-table-column label="报录比" min-width="104" align="center">
                    <template #default="{ row }">
                      <span v-if="row.actualNum && row.applyNum">{{ (row.applyNum / row.actualNum).toFixed(1) + ':1' }}</span>
                      <span v-else class="no-data">{{ EMPTY_TEXT }}</span>
                    </template>
                  </el-table-column>
                </el-table>
              </template>
            </el-tab-pane>
          </el-tabs>
        </template>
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
import { Link, Search } from '@element-plus/icons-vue'
import * as echarts from 'echarts'
import request from '../api'
import { useIsNarrow } from '../composables/useIsNarrow'
import { parseEval, evalTagLabel } from '../utils/eval'

const isNarrow = useIsNarrow()
/** 官方未公布/查证不到的数据统一口径 */
const EMPTY_TEXT = '暂无官方数据'

const route = useRoute()
const router = useRouter()
const detail = ref(null)
const selectedYear = ref(null)
const majorKeyword = ref('')
const activeGroup = ref('')
const selectedId = ref('')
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

const evalEntries = computed(() => parseEval(detail.value?.school?.disciplineEval))

/** 招生专业按门类分组（门类升序；组内保持后端顺序：年度倒序、专业代码升序） */
const groups = computed(() => {
  const list = detail.value?.enrollments || []
  const map = new Map()
  for (const e of list) {
    const gate = e.mldm || 'ZZ'
    if (!map.has(gate)) {
      map.set(gate, {
        key: gate,
        label: e.mldm ? `${e.mldm} ${e.mlmc || ''}`.trim() : '其他门类',
        items: []
      })
    }
    map.get(gate).items.push(e)
  }
  return Array.from(map.values()).sort((a, b) => a.key.localeCompare(b.key))
})

/** 页内专业搜索：按专业代码/名称/学院/初试科目过滤分组内专业，空组隐藏 */
const visibleGroups = computed(() => {
  const kw = majorKeyword.value.trim().toLowerCase()
  if (!kw) return groups.value
  return groups.value
    .map(g => ({
      ...g,
      items: g.items.filter(e => [e.majorCode, e.majorName, e.dwzymc, e.initialExam]
        .filter(Boolean).some(t => String(t).toLowerCase().includes(kw)))
    }))
    .filter(g => g.items.length > 0)
})

const currentGroup = computed(() =>
  visibleGroups.value.find(g => g.key === activeGroup.value) || visibleGroups.value[0] || null)
const currentGroupItems = computed(() => currentGroup.value?.items || [])

const currentEnrollment = computed(() => {
  const items = currentGroupItems.value
  if (!items.length) return null
  return items.find(e => String(e.id) === selectedId.value) || items[0]
})

const currentAdmissions = computed(() => currentEnrollment.value?.admissions || [])

function optionLabel(e) {
  const parts = [`${e.year} · ${e.majorCode} ${e.majorName}`]
  if (e.dwzymc) parts.push(e.dwzymc)
  if (e.xxfs && e.xxfs !== '全日制') parts.push(e.xxfs)
  return parts.join(' · ')
}

/** 可选招生年度（后端 availableYears 降序）；默认展示最新年度，可选「全部年度」 */
const availableYears = computed(() => detail.value?.availableYears || [])

async function load(year) {
  const y = year !== undefined ? year : selectedYear.value
  const params = y !== null && y !== undefined ? { year: y } : {}
  detail.value = await request.get(`/schools/${route.params.id}`, { params })
  // 首次加载由后端确定默认年度（最新年度）；空数据院校保持 0（全部年度）
  if (selectedYear.value === null) {
    selectedYear.value = detail.value.year ?? (availableYears.value[0] ?? 0)
  }
  majorKeyword.value = ''
  const first = groups.value[0]
  activeGroup.value = first ? first.key : ''
  selectedId.value = first && first.items[0] ? String(first.items[0].id) : ''
  await nextTick()
  renderChart()
}

function onYearChange(y) {
  // 切换年度：按年度重新拉取详情（默认仅返回最新年度，按年度筛选缩小首屏载荷）
  load(y)
}

watch(visibleGroups, vg => {
  if (!vg.length) return
  if (!vg.some(g => g.key === activeGroup.value)) {
    activeGroup.value = vg[0].key
  }
})

watch(() => currentEnrollment.value?.id, async () => {
  await nextTick()
  renderChart()
})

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
    // 带上报考意向中的目标专业：报告第二节按门类分节时优先列示同专业类相关专业
    try {
      const intent = await request.get('/intent')
      if (intent?.majorCode) params.majorCode = intent.majorCode
    } catch (e) {
      // 未填写意向或接口异常时不带意向专业，报告仍可正常导出
    }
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

window.addEventListener('resize', handleResize)
onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  if (chart) { chart.dispose(); chart = null }
})
watch(() => route.params.id, () => {
  if (!route.params.id) return
  selectedYear.value = null
  load()
})
onMounted(() => load())
</script>

<style scoped>
.detail-page { display: flex; flex-direction: column; gap: 18px; }
.head-tools { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.year-select { width: 116px; }
.trunc-alert { margin-bottom: 10px; }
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
.card-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.major-search { width: 240px; max-width: 100%; }
.enroll-pick { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 14px; }
.pick-label { font-size: 13px; color: var(--c-text-2); font-weight: 500; flex-shrink: 0; }
.pick-select { width: 420px; max-width: 100%; }
.no-data { color: var(--c-text-3); font-size: 12px; }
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
