<template>
  <el-card class="page-card">
    <template #header><span>考研信息管理 · 录入 / 查询 / 修改 / 删除 / 批量导入导出</span></template>

    <el-form :inline="true" class="filter-form admin-filter">
      <el-form-item label="关键词" style="width: 250px">
        <el-input v-model="query.keyword" placeholder="院校名 / 专业代码 / 专业名" clearable @keyup.enter="search" />
      </el-form-item>
      <el-form-item label="年度" style="width: 140px">
        <el-input-number v-model="query.year" :min="2000" :max="2100" placeholder="如 2026" clearable controls-position="right" />
      </el-form-item>
      <el-form-item class="filter-actions">
        <el-button type="primary" @click="search">查 询</el-button>
        <el-button @click="reset">重 置</el-button>
        <el-button type="success" @click="openCreate">新增招生信息</el-button>
        <el-button @click="downloadTemplate">下载导入模板</el-button>
        <el-button @click="triggerImport" :loading="importing">Excel 批量导入</el-button>
        <el-button @click="exportExcel">导出 Excel</el-button>
        <el-button @click="router.push('/admin/logs')">查看操作日志</el-button>
        <input ref="fileInput" type="file" accept=".xlsx,.xls" style="display: none" @change="onFileChange" />
      </el-form-item>
    </el-form>

    <el-table :key="isNarrow ? 'narrow' : 'wide'" :data="records" v-loading="loading" border size="small" style="width: 100%" class="admin-table">
      <el-table-column prop="id" label="ID" width="56" align="center" />
      <el-table-column prop="year" label="招生年度" width="80" align="center" />
      <el-table-column prop="schoolName" label="培养单位" min-width="100" show-overflow-tooltip />
      <el-table-column prop="majorCode" label="专业代码" width="82" align="center" />
      <el-table-column prop="majorName" label="专业名称" min-width="110" show-overflow-tooltip />
      <el-table-column prop="initialExam" label="初试科目" min-width="128" show-overflow-tooltip />
      <el-table-column prop="retestExam" label="复试科目" min-width="124" show-overflow-tooltip />
      <el-table-column prop="retestNote" label="考纲说明" width="104" show-overflow-tooltip />
      <el-table-column prop="planNum" label="拟招" width="62" align="center" />
      <el-table-column prop="dataSource" label="数据来源" width="92" show-overflow-tooltip />
      <el-table-column label="操作" width="156" :fixed="isNarrow ? false : 'right'">
        <template #default="{ row }">
          <el-button size="small" type="primary" link @click="openEdit(row)">修改</el-button>
          <el-button size="small" type="danger" link @click="remove(row)">删除</el-button>
          <el-button size="small" type="warning" link @click="openAdmission(row)">录取数据</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
      <el-pagination background layout="prev, pager, next, total" :total="total"
        :page-size="query.pageSize" :current-page="query.pageNo" @current-change="p => { query.pageNo = p; load() }" />
    </div>

    <!-- 新增 / 修改 -->
    <el-dialog v-model="dialogVisible" :title="editing ? '修改招生信息' : '新增招生信息'" width="640px">
      <el-form :model="form" label-width="110px">
        <el-form-item label="招生年度" required>
          <el-input-number v-model="form.year" :min="2000" :max="2100" />
        </el-form-item>
        <el-form-item label="培养单位" required>
          <el-select v-model="form.schoolId" filterable style="width: 320px" placeholder="请选择院校">
            <el-option v-for="s in schoolOptions" :key="s.id" :label="schoolOptionLabel(s)" :value="s.id" />
          </el-select>
          <el-button link type="primary" @click="router.push('/admin/schools')">没有？去院校管理新增</el-button>
        </el-form-item>
        <el-form-item label="专业代码" required>
          <el-input v-model="form.majorCode" placeholder="如 081200" style="width: 320px" />
        </el-form-item>
        <el-form-item label="专业名称" required>
          <el-input v-model="form.majorName" placeholder="如 计算机科学与技术" style="width: 320px" />
        </el-form-item>
        <el-form-item label="初试科目" required>
          <el-input v-model="form.initialExam" placeholder="如 408 计算机学科专业基础" style="width: 400px" />
        </el-form-item>
        <el-form-item label="复试科目">
          <el-input v-model="form.retestExam" placeholder="如 548 计算机综合（上机）" style="width: 400px" />
        </el-form-item>
        <el-form-item label="考纲说明">
          <el-input v-model="form.retestNote" placeholder="官方未公布考纲与参考书时请标注" style="width: 400px" />
        </el-form-item>
        <el-form-item label="拟招生人数">
          <el-input-number v-model="form.planNum" :min="0" :max="500" />
        </el-form-item>
        <el-form-item label="学费(元/年)">
          <el-input-number v-model="form.tuition" :min="0" :max="100000" :step="1000" />
        </el-form-item>
        <el-form-item label="数据来源">
          <el-input v-model="form.dataSource" placeholder="如 研招网 2026 招生简章" style="width: 400px" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取 消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保 存</el-button>
      </template>
    </el-dialog>

    <!-- 录取数据 -->
    <el-dialog v-model="admissionVisible" :title="`历年录取数据（招生专业 #${admissionForm.enrollmentId}）`" width="680px">
      <el-alert v-if="!admissionLoading && existingAdmissions.length" type="info" :closable="false" class="mb8"
        title="下方是已录入的历年数据。选择已有年度会回填真实值，保存即覆盖该年度；选择未录入的年度则为新增。" />
      <el-table v-if="existingAdmissions.length" :data="existingAdmissions" size="small" border class="mb8" max-height="220">
        <el-table-column prop="year" label="年份" width="70" />
        <el-table-column prop="scoreLine" label="复试线" width="80" />
        <el-table-column prop="politicsLine" label="政治" width="70" />
        <el-table-column prop="englishLine" label="英语" width="70" />
        <el-table-column prop="majorLine" label="专业课" width="80" />
        <el-table-column prop="applyNum" label="报考" width="80" />
        <el-table-column prop="actualNum" label="录取" width="80" />
        <el-table-column label="操作" width="80">
          <template #default="{ row }">
            <el-button size="small" link type="primary" @click="fillFrom(row)">回填</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-form :model="admissionForm" label-width="110px" v-loading="admissionLoading">
        <el-form-item label="年份" required>
          <el-input-number v-model="admissionForm.year" :min="2000" :max="2100" @change="onYearChange" />
          <span class="year-hint" :class="{ warn: yearExists }">
            {{ yearExists ? '该年度已有数据，保存将覆盖' : '该年度暂无数据，保存将新增' }}
          </span>
        </el-form-item>
        <el-form-item label="复试分数线"><el-input-number v-model="admissionForm.scoreLine" :min="0" :max="500" /></el-form-item>
        <el-form-item label="政治单科线"><el-input-number v-model="admissionForm.politicsLine" :min="0" :max="100" /></el-form-item>
        <el-form-item label="英语单科线"><el-input-number v-model="admissionForm.englishLine" :min="0" :max="100" /></el-form-item>
        <el-form-item label="专业课线"><el-input-number v-model="admissionForm.majorLine" :min="0" :max="150" /></el-form-item>
        <el-form-item label="报考人数"><el-input-number v-model="admissionForm.applyNum" :min="0" :max="10000" /></el-form-item>
        <el-form-item label="录取人数"><el-input-number v-model="admissionForm.actualNum" :min="0" :max="5000" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="admissionVisible = false">关 闭</el-button>
        <el-button type="primary" :loading="saving" @click="saveAdmission">
          {{ yearExists ? '覆盖保存' : '新增保存' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 导入结果 -->
    <el-dialog v-model="importVisible" title="Excel 批量导入结果" width="620px">
      <el-descriptions :column="3" border size="small">
        <el-descriptions-item label="总行数">{{ importResult.total }}</el-descriptions-item>
        <el-descriptions-item label="成功">{{ importResult.success }}</el-descriptions-item>
        <el-descriptions-item label="异常">{{ importResult.failed }}</el-descriptions-item>
      </el-descriptions>
      <div v-if="importResult.failures?.length" class="fail-list">
        <div class="fail-title">异常/跳过明细（非法行与重复行不阻断整批导入）</div>
        <ul>
          <li v-for="(f, i) in importResult.failures" :key="i">{{ f }}</li>
        </ul>
      </div>
      <template #footer>
        <el-button type="primary" @click="importVisible = false">知道了</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '../../api'
import { useIsNarrow } from '../../composables/useIsNarrow'

const isNarrow = useIsNarrow()

const router = useRouter()
const records = ref([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const importing = ref(false)
const schoolOptions = ref([])
const fileInput = ref(null)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', year: undefined })

const dialogVisible = ref(false)
const editing = ref(false)
const editId = ref(null)
const form = reactive({
  year: 2026, schoolId: undefined, majorCode: '', majorName: '',
  initialExam: '', retestExam: '', retestNote: '官方未公布', planNum: 30, tuition: 8000,
  dataSource: '管理员录入'
})

const admissionVisible = ref(false)
const admissionLoading = ref(false)
const existingAdmissions = ref([])
// 新增年度时不预填任何"看起来像真实数据"的默认值，避免误保存把真实数据覆盖掉
const admissionForm = reactive({
  enrollmentId: null, year: undefined, scoreLine: undefined, politicsLine: undefined,
  englishLine: undefined, majorLine: undefined, applyNum: undefined, actualNum: undefined
})
const yearExists = computed(() => existingAdmissions.value.some(a => a.year === admissionForm.year))

const importVisible = ref(false)
const importResult = reactive({ total: 0, success: 0, failed: 0, failures: [] })

function schoolOptionLabel(s) {
  const meta = [s.province, s.level].filter(Boolean).join('·')
  return meta ? `${s.name}（${meta}）` : s.name
}

function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, { pageNo: 1, keyword: '', year: undefined }); load() }

async function load() {
  loading.value = true
  try {
    const params = { pageNo: query.pageNo, pageSize: query.pageSize }
    if (query.keyword) params.keyword = query.keyword
    if (query.year) params.year = query.year
    const data = await request.get('/admin/enrollments', { params })
    records.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

async function loadSchoolOptions() {
  schoolOptions.value = await request.get('/admin/schools/options')
}

function openCreate() {
  editing.value = false
  editId.value = null
  Object.assign(form, {
    year: new Date().getFullYear(), schoolId: undefined, majorCode: '', majorName: '',
    initialExam: '', retestExam: '', retestNote: '官方未公布', planNum: 30, tuition: 8000,
    dataSource: '管理员录入'
  })
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = true
  editId.value = row.id
  Object.assign(form, {
    year: row.year, schoolId: row.schoolId, majorCode: row.majorCode, majorName: row.majorName,
    initialExam: row.initialExam, retestExam: row.retestExam, retestNote: row.retestNote,
    planNum: row.planNum, tuition: row.tuition, dataSource: row.dataSource
  })
  dialogVisible.value = true
}

async function save() {
  if (!form.schoolId || !form.majorCode || !form.majorName || !form.initialExam || !form.year) {
    ElMessage.warning('请完整填写招生年度、培养单位、专业代码、专业名称与初试科目')
    return
  }
  saving.value = true
  try {
    if (editing.value) {
      await request.put(`/admin/enrollments/${editId.value}`, form)
      ElMessage.success('修改成功')
    } else {
      await request.post('/admin/enrollments', form)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  await ElMessageBox.confirm(
    `确认删除 ${row.year} 年 ${row.schoolName}（${row.majorCode}）的招生记录？关联的历年录取数据将一并删除。`,
    '删除确认', { type: 'warning' })
  await request.delete(`/admin/enrollments/${row.id}`)
  ElMessage.success('删除成功')
  load()
}

function blankAdmission(enrollmentId, year) {
  return {
    enrollmentId, year, scoreLine: undefined, politicsLine: undefined,
    englishLine: undefined, majorLine: undefined, applyNum: undefined, actualNum: undefined
  }
}

function fillFrom(row) {
  Object.assign(admissionForm, {
    enrollmentId: row.enrollmentId, year: row.year, scoreLine: row.scoreLine,
    politicsLine: row.politicsLine, englishLine: row.englishLine, majorLine: row.majorLine,
    applyNum: row.applyNum, actualNum: row.actualNum
  })
}

function onYearChange() {
  const hit = existingAdmissions.value.find(a => a.year === admissionForm.year)
  if (hit) {
    fillFrom(hit)
  } else {
    Object.assign(admissionForm, blankAdmission(admissionForm.enrollmentId, admissionForm.year))
  }
}

async function openAdmission(row) {
  Object.assign(admissionForm, blankAdmission(row.id, row.year - 1))
  existingAdmissions.value = []
  admissionVisible.value = true
  admissionLoading.value = true
  try {
    // 关键：先加载已有数据再让管理员操作，不再"凭默认值直接保存"
    const list = await request.get(`/admin/enrollments/${row.id}/admission`)
    existingAdmissions.value = list || []
    // 有数据时默认落在最新已录入年度（回填真实值），无数据时才用上一年度
    const targetYear = existingAdmissions.value.length ? existingAdmissions.value[0].year : row.year - 1
    Object.assign(admissionForm, blankAdmission(row.id, targetYear))
    onYearChange()
  } finally {
    admissionLoading.value = false
  }
}

async function saveAdmission() {
  if (!admissionForm.year) {
    ElMessage.warning('请填写年份')
    return
  }
  const overwrite = yearExists.value
  if (overwrite) {
    try {
      await ElMessageBox.confirm(
        `${admissionForm.year} 年录取数据已存在，保存将覆盖原有数据，确认继续？`,
        '覆盖确认', { type: 'warning' })
    } catch {
      return
    }
  }
  saving.value = true
  try {
    await request.post('/admin/enrollments/admission', admissionForm, { params: { overwrite } })
    ElMessage.success(overwrite ? '录取数据已覆盖' : '录取数据已新增')
    admissionVisible.value = false
  } finally {
    saving.value = false
  }
}

// ---------- Excel 导入导出 ----------
function downloadBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.click()
  URL.revokeObjectURL(url)
}

async function downloadTemplate() {
  const blob = await request.get('/admin/enrollments/template', { responseType: 'blob' })
  downloadBlob(blob, '考研信息导入模板.xlsx')
}

async function exportExcel() {
  const params = {}
  if (query.keyword) params.keyword = query.keyword
  if (query.year) params.year = query.year
  const blob = await request.get('/admin/enrollments/export', { params, responseType: 'blob' })
  downloadBlob(blob, '考研信息导出.xlsx')
}

function triggerImport() {
  fileInput.value?.click()
}

async function onFileChange(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  importing.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    const data = await request.post('/admin/enrollments/import', fd, {
      headers: { 'Content-Type': 'multipart/form-data' }
    })
    Object.assign(importResult, data)
    importVisible.value = true
    ElMessage.success(`导入完成：成功 ${data.success} 行，异常 ${data.failed} 行`)
    load()
  } finally {
    importing.value = false
  }
}

onMounted(() => {
  load()
  loadSchoolOptions()
})
</script>

<style scoped>
.pager { display: flex; justify-content: flex-end; margin-top: 16px; }
.fail-list { margin-top: 12px; max-height: 260px; overflow: auto; }
.fail-title { font-weight: 600; margin-bottom: 6px; color: #b54708; }
.fail-list ul { padding-left: 18px; margin: 0; }
.fail-list li { font-size: 13px; line-height: 1.8; color: #606266; }
.year-hint { margin-left: 12px; font-size: 12px; color: #67c23a; }
.year-hint.warn { color: #e6a23c; font-weight: 600; }
</style>
