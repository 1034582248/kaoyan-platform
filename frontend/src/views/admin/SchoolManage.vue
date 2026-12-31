<template>
  <el-card class="page-card">
    <template #header><span>院校管理 · 新增 / 修改 / 删除</span></template>

    <el-form :inline="true" class="filter-form admin-filter">
      <el-form-item label="关键词" style="width: 260px">
        <el-input v-model="query.keyword" placeholder="院校名 / 省份 / 城市" clearable @keyup.enter="search" />
      </el-form-item>
      <el-form-item class="filter-actions">
        <el-button type="primary" @click="search">查 询</el-button>
        <el-button @click="reset">重 置</el-button>
        <el-button type="success" @click="openCreate">新增院校</el-button>
      </el-form-item>
    </el-form>

    <el-table :key="isNarrow ? 'narrow' : 'wide'" :data="records" v-loading="loading" border size="small" style="width: 100%" class="admin-table">
      <el-table-column prop="id" label="ID" width="56" align="center" />
      <el-table-column prop="name" label="院校名称" min-width="150" show-overflow-tooltip />
      <el-table-column prop="province" label="省份" width="86" />
      <el-table-column prop="city" label="城市" width="86" />
      <el-table-column prop="level" label="层次" width="78" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.level === '985' ? 'danger' : row.level === '211' ? 'warning' : 'info'">{{ row.level }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="type" label="类型" width="72" />
      <el-table-column label="学科评估" width="70" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.disciplineEval" size="small" :type="row.disciplineEval.startsWith('A') ? 'warning' : 'info'">{{ row.disciplineEval }}</el-tag>
          <span v-else>—</span>
        </template>
      </el-table-column>
      <el-table-column prop="description" label="简介" min-width="200" show-overflow-tooltip />
      <el-table-column prop="dataSource" label="数据来源" width="128" show-overflow-tooltip />
      <el-table-column label="操作" width="112" :fixed="isNarrow ? false : 'right'">
        <template #default="{ row }">
          <el-button size="small" type="primary" link @click="openEdit(row)">修改</el-button>
          <el-button size="small" type="danger" link @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
      <el-pagination background layout="prev, pager, next, total" :total="total"
        :page-size="query.pageSize" :current-page="query.pageNo" @current-change="p => { query.pageNo = p; load() }" />
    </div>

    <el-dialog v-model="dialogVisible" :title="editing ? '修改院校' : '新增院校'" width="560px">
      <el-form :model="form" label-width="100px">
        <el-form-item label="院校名称" required>
          <el-input v-model="form.name" placeholder="如 北京科技大学" style="width: 360px" />
        </el-form-item>
        <el-form-item label="省份" required>
          <el-select v-model="form.province" filterable allow-create style="width: 220px" placeholder="选择或输入">
            <el-option v-for="d in provinces" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item label="城市">
          <el-input v-model="form.city" style="width: 220px" />
        </el-form-item>
        <el-form-item label="层次" required>
          <el-select v-model="form.level" style="width: 220px">
            <el-option v-for="d in levels" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-input v-model="form.type" placeholder="如 理工 / 综合 / 师范" style="width: 220px" />
        </el-form-item>
        <el-form-item label="学科评估">
          <el-select v-model="form.disciplineEval" style="width: 220px" clearable placeholder="未参评留空">
            <el-option v-for="g in evalGrades" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="简介">
          <el-input v-model="form.description" type="textarea" :rows="3" style="width: 420px" />
        </el-form-item>
        <el-form-item label="学校官网">
          <el-input v-model="form.officialSite" placeholder="https://www.xxx.edu.cn" style="width: 420px" />
        </el-form-item>
        <el-form-item label="简章入口">
          <el-input v-model="form.admissionSite" placeholder="研究生院/招生网地址，未补录可留空" style="width: 420px" />
        </el-form-item>
        <el-form-item label="数据来源">
          <el-input v-model="form.dataSource" placeholder="如 研招网院校库" style="width: 420px" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取 消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保 存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '../../api'
import { useIsNarrow } from '../../composables/useIsNarrow'

const isNarrow = useIsNarrow()

const records = ref([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const provinces = ref([])
const levels = ref([])
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '' })
const dialogVisible = ref(false)
const editing = ref(false)
const editId = ref(null)
const form = reactive({
  name: '', province: '', city: '', level: '普通', type: '', disciplineEval: '',
  officialSite: '', admissionSite: '', description: '', dataSource: '管理员录入'
})
const evalGrades = ['A+', 'A', 'A-', 'B+', 'B', 'B-', 'C+', 'C', 'C-']

function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, { pageNo: 1, keyword: '' }); load() }

async function load() {
  loading.value = true
  try {
    const params = { pageNo: query.pageNo, pageSize: query.pageSize }
    if (query.keyword) params.keyword = query.keyword
    const data = await request.get('/admin/schools', { params })
    records.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = false
  editId.value = null
  Object.assign(form, {
    name: '', province: '', city: '', level: '普通', type: '', disciplineEval: '',
    officialSite: '', admissionSite: '', description: '', dataSource: '管理员录入'
  })
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = true
  editId.value = row.id
  Object.assign(form, {
    name: row.name, province: row.province, city: row.city, level: row.level,
    type: row.type, disciplineEval: row.disciplineEval || '',
    officialSite: row.officialSite || '', admissionSite: row.admissionSite || '',
    description: row.description, dataSource: row.dataSource
  })
  dialogVisible.value = true
}

async function save() {
  if (!form.name || !form.province || !form.level) {
    ElMessage.warning('院校名称、省份与层次为必填项')
    return
  }
  saving.value = true
  try {
    if (editing.value) {
      await request.put(`/admin/schools/${editId.value}`, form)
      ElMessage.success('修改成功')
    } else {
      await request.post('/admin/schools', form)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  await ElMessageBox.confirm(`确认删除院校「${row.name}」？存在招生记录时不允许删除。`, '删除确认', { type: 'warning' })
  await request.delete(`/admin/schools/${row.id}`)
  ElMessage.success('删除成功')
  load()
}

onMounted(async () => {
  load()
  provinces.value = await request.get('/dicts/province')
  levels.value = await request.get('/dicts/level')
})
</script>

<style scoped>
.pager { display: flex; justify-content: flex-end; margin-top: 16px; }
</style>
