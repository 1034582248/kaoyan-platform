<template>
  <el-card class="page-card">
    <template #header>
      <div class="card-head">
        <span>院校信息 · 筛选与查询</span>
        <span class="card-hint">共 {{ total }} 所院校，支持按地区、层次、门类、专业与初试科目组合筛选</span>
      </div>
    </template>

    <el-form :inline="true" class="filter-form school-filter">
      <el-form-item label="关键词">
        <el-input v-model="query.keyword" placeholder="院校名称" clearable @keyup.enter="search" />
      </el-form-item>
      <el-form-item label="地区">
        <el-select v-model="query.province" placeholder="全部" clearable>
          <el-option v-for="d in provinces" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
        </el-select>
      </el-form-item>
      <el-form-item label="层次">
        <el-select v-model="query.level" placeholder="全部" clearable>
          <el-option v-for="d in levels" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
        </el-select>
      </el-form-item>
      <el-form-item label="学科评估">
        <el-select v-model="query.eval" placeholder="全部" clearable>
          <el-option v-for="g in evalGrades" :key="g" :label="g" :value="g" />
        </el-select>
      </el-form-item>
      <el-form-item label="门类">
        <el-select v-model="query.mldm" placeholder="全部门类" clearable class="w-gate">
          <el-option v-for="d in mldmOptions" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
        </el-select>
      </el-form-item>
      <el-form-item label="专业名称">
        <el-input v-model="query.majorName" placeholder="如 计算机（至少 2 字）" clearable maxlength="20" class="w-major-name" @keyup.enter="search" />
      </el-form-item>
      <el-form-item label="专业代码">
        <el-select v-model="query.majorCode" placeholder="全部" clearable>
          <el-option v-for="d in majors" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
        </el-select>
      </el-form-item>
      <el-form-item label="学习方式">
        <el-select v-model="query.xxfs" placeholder="全部" clearable class="w-xxfs">
          <el-option label="全日制" value="全日制" />
          <el-option label="非全日制" value="非全日制" />
        </el-select>
      </el-form-item>
      <el-form-item label="初试科目">
        <el-select v-model="query.initialExam" placeholder="全部" clearable>
          <el-option v-for="d in examTypes" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
        </el-select>
      </el-form-item>
      <el-form-item class="filter-actions">
        <el-button type="primary" @click="search">查 询</el-button>
        <el-button @click="reset">重 置</el-button>
      </el-form-item>
    </el-form>

    <el-table :key="isNarrow ? 'narrow' : 'wide'" :data="records" v-loading="loading" size="small" style="width: 100%" class="school-table">
      <el-table-column prop="name" label="院校" min-width="144" :fixed="isNarrow ? false : 'left'">
        <template #default="{ row }">
          <el-link type="primary" class="school-link" @click="router.push(`/schools/${row.id}`)">{{ row.name }}</el-link>
        </template>
      </el-table-column>
      <el-table-column label="地区" width="104">
        <template #default="{ row }"><span class="region-text">{{ displayRegion(row) || '—' }}</span></template>
      </el-table-column>
      <el-table-column prop="level" label="层次" width="72" align="center">
        <template #default="{ row }">
          <el-tag :type="row.level === '985' ? 'danger' : row.level === '211' ? 'warning' : 'info'" size="small" class="lv-tag">{{ row.level }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="学科评估" width="68" align="center">
        <template #default="{ row }">
          <el-tag v-if="evalGrade(row.disciplineEval)" :type="evalTagType(evalGrade(row.disciplineEval))" size="small" class="eval-tag"
            :title="evalTitle(row.disciplineEval)">{{ evalGrade(row.disciplineEval) }}</el-tag>
          <span v-else class="dash">—</span>
        </template>
      </el-table-column>
      <el-table-column prop="type" label="类型" width="46" />
      <el-table-column prop="enrollYear" label="招生年度" width="80" align="center" />
      <el-table-column prop="majorCode" label="专业代码" width="72" align="center">
        <template #default="{ row }"><span class="code-text">{{ row.majorCode }}</span></template>
      </el-table-column>
      <el-table-column prop="majorName" label="命中专业" width="112">
        <template #default="{ row }"><span :title="row.majorName" class="ellipsis">{{ row.majorName }}</span></template>
      </el-table-column>
      <el-table-column label="相关专业数" width="84" align="center">
        <template #default="{ row }">
          <el-tooltip content="当前筛选条件下该校命中的专业数（按专业代码去重）" placement="top" :show-after="400">
            <span class="major-count">{{ row.majorCount != null ? row.majorCount : '—' }} 个</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column prop="initialExam" label="初试科目" min-width="136" show-overflow-tooltip />
      <el-table-column label="最新复试线" width="86" align="center">
        <template #default="{ row }">
          <span v-if="row.latestScoreLine" class="score-text" :title="row.latestScoreYear ? `${row.latestScoreYear} 年` : ''">{{ row.latestScoreLine }} 分</span>
          <span v-else class="dash">—</span>
        </template>
      </el-table-column>
      <el-table-column label="报录比" width="66" align="center">
        <template #default="{ row }">
          <span v-if="row.avgRatio" class="ratio-badge">{{ row.avgRatio.toFixed(1) }}:1</span>
          <span v-else class="dash">—</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="124" :fixed="isNarrow ? false : 'right'">
        <template #default="{ row }">
          <el-button size="small" :type="row.favorited ? 'warning' : 'default'" @click="toggleFav(row)">
            {{ row.favorited ? '已收藏' : '收藏' }}
          </el-button>
          <el-button size="small" @click="addCompare(row)">对比</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
      <el-pagination background layout="prev, pager, next, total" :total="total"
        :page-size="query.pageSize" :current-page="query.pageNo" @current-change="p => { query.pageNo = p; load() }" />
    </div>
  </el-card>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../api'
import { useIsNarrow } from '../composables/useIsNarrow'
import { evalGradeOf, evalFullTitle } from '../utils/eval'

const isNarrow = useIsNarrow()

const router = useRouter()
const records = ref([])
const total = ref(0)
const loading = ref(false)
const provinces = ref([])
const levels = ref([])
const mldmOptions = ref([])
const examTypes = ref([])
const evalGrades = ['A+', 'A', 'A-', 'B+', 'B', 'B-', 'C+', 'C', 'C-']
function evalGrade(v) { return evalGradeOf(v) }
function evalTitle(v) { return evalFullTitle(v) }
function evalTagType(g) {
  if (g === 'A+' || g === 'A') return 'danger'
  if (g === 'A-') return 'warning'
  if (g === 'B+' || g === 'B') return 'primary'
  return 'info'
}
const majors = ref([])
const query = reactive({
  pageNo: 1, pageSize: 10, keyword: '', province: '', level: '', eval: '',
  mldm: '', majorName: '', majorCode: '', xxfs: '', initialExam: ''
})

function displayRegion(row) {
  const p = row.province ? String(row.province).trim() : ''
  const c = row.city ? String(row.city).trim() : ''
  return [p, p && c && p === c ? '' : c].filter(Boolean).join(' ')
}

function search() {
  // 审查 P2-6：专业名称模糊搜索至少 2 个字符（单字会命中大量名称，后端 IN 列表过大且查询退化）
  if ((query.majorName || '').trim().length === 1) {
    ElMessage.warning('专业名称至少输入 2 个字符')
    return
  }
  query.pageNo = 1
  load()
}
function reset() {
  Object.assign(query, {
    pageNo: 1, keyword: '', province: '', level: '', eval: '',
    mldm: '', majorName: '', majorCode: '', xxfs: '', initialExam: ''
  })
  load()
}

async function load() {
  loading.value = true
  try {
    const params = Object.fromEntries(Object.entries(query).filter(([, v]) => v !== '' && v != null))
    const data = await request.get('/schools', { params })
    records.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

async function toggleFav(row) {
  const data = await request.post(`/behavior/favorite/${row.id}`)
  row.favorited = data.favorited
  ElMessage.success(data.favorited ? '已收藏' : '已取消收藏')
}

const compareList = JSON.parse(localStorage.getItem('compareList') || '[]')
function addCompare(row) {
  if (!compareList.find(id => id === row.id)) {
    compareList.push(row.id)
    localStorage.setItem('compareList', JSON.stringify(compareList))
  }
  ElMessage.success(`已加入对比（当前 ${compareList.length} 所，最多 4 所）`)
}

onMounted(async () => {
  load()
  provinces.value = await request.get('/dicts/province')
  levels.value = await request.get('/dicts/level')
  majors.value = await request.get('/dicts/major')
  mldmOptions.value = await request.get('/dicts/mldm')
  examTypes.value = await request.get('/dicts/examType')
})
</script>

<style scoped>
.card-head { display: flex; align-items: baseline; gap: 12px; flex-wrap: wrap; }
.card-hint { font-size: 12.5px; color: var(--c-text-3); font-weight: 400; }
.w-gate { width: 120px; }
.w-major-name { width: 150px; }
.w-xxfs { width: 108px; }
.school-link { font-weight: 600; }
.region-text { color: var(--c-text); }
.code-text { font-variant-numeric: tabular-nums; color: var(--c-text); }
.ellipsis { display: inline-block; max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; vertical-align: bottom; }
.major-count { color: #1d4ed8; font-weight: 600; font-variant-numeric: tabular-nums; }
.score-text { font-weight: 600; color: #1d4ed8; font-variant-numeric: tabular-nums; }
.ratio-badge {
  display: inline-block;
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  color: #0f766e;
  background: #effcf9;
  border: 1px solid #c6f1e7;
  font-variant-numeric: tabular-nums;
}
.dash { color: var(--c-text-3); }
.school-table :deep(.el-table__row) { height: 46px; }
@media (max-width: 768px) {
  .card-hint { display: none; }
}
</style>
