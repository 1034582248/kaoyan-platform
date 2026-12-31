<template>
  <el-card class="page-card">
    <template #header><span>资讯管理 · 新增 / 修改 / 删除</span></template>

    <el-form :inline="true" class="filter-form admin-filter">
      <el-form-item label="标题" style="width: 250px">
        <el-input v-model="query.keyword" placeholder="资讯标题" clearable @keyup.enter="search" />
      </el-form-item>
      <el-form-item label="分类" style="width: 150px">
        <el-select v-model="query.category" clearable placeholder="全部">
          <el-option v-for="d in categories" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
        </el-select>
      </el-form-item>
      <el-form-item class="filter-actions">
        <el-button type="primary" @click="search">查 询</el-button>
        <el-button @click="reset">重 置</el-button>
        <el-button type="success" @click="openCreate">新增资讯</el-button>
      </el-form-item>
    </el-form>

    <el-table :key="isNarrow ? 'narrow' : 'wide'" :data="records" v-loading="loading" border size="small" style="width: 100%" class="admin-table">
      <el-table-column prop="id" label="ID" width="56" align="center" />
      <el-table-column prop="title" label="标题" min-width="250" show-overflow-tooltip />
      <el-table-column prop="category" label="分类" width="108" align="center">
        <template #default="{ row }"><el-tag size="small">{{ row.category }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="source" label="来源" width="150" show-overflow-tooltip />
      <el-table-column prop="publishTime" label="发布时间" width="156">
        <template #default="{ row }"><span class="time-text">{{ fmtTime(row.publishTime) }}</span></template>
      </el-table-column>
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

    <el-dialog v-model="dialogVisible" :title="editing ? '修改资讯' : '新增资讯'" width="680px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" style="width: 520px" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="form.category" allow-create filterable style="width: 220px">
            <el-option v-for="d in categories" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item label="来源">
          <el-input v-model="form.source" placeholder="如 研招网" style="width: 320px" />
        </el-form-item>
        <el-form-item label="内容" required>
          <el-input v-model="form.content" type="textarea" :rows="8" style="width: 560px" />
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
const categories = ref([])
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', category: '' })
const dialogVisible = ref(false)
const editing = ref(false)
const editId = ref(null)
const form = reactive({ title: '', category: '', source: '', content: '' })

function fmtTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 16) : '—'
}

function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, { pageNo: 1, keyword: '', category: '' }); load() }

async function load() {
  loading.value = true
  try {
    const params = { pageNo: query.pageNo, pageSize: query.pageSize }
    if (query.keyword) params.keyword = query.keyword
    if (query.category) params.category = query.category
    const data = await request.get('/admin/news', { params })
    records.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = false
  editId.value = null
  Object.assign(form, { title: '', category: '', source: '', content: '' })
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = true
  editId.value = row.id
  Object.assign(form, { title: row.title, category: row.category, source: row.source, content: row.content })
  dialogVisible.value = true
}

async function save() {
  if (!form.title || !form.content) {
    ElMessage.warning('标题与内容为必填项')
    return
  }
  saving.value = true
  try {
    if (editing.value) {
      await request.put(`/admin/news/${editId.value}`, form)
      ElMessage.success('修改成功')
    } else {
      await request.post('/admin/news', form)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  await ElMessageBox.confirm(`确认删除资讯「${row.title}」？`, '删除确认', { type: 'warning' })
  await request.delete(`/admin/news/${row.id}`)
  ElMessage.success('删除成功')
  load()
}

onMounted(async () => {
  load()
  try {
    categories.value = await request.get('/dicts/news_category')
  } catch (e) {
    categories.value = []
  }
})
</script>

<style scoped>
.pager { display: flex; justify-content: flex-end; margin-top: 16px; }
.time-text { color: var(--c-text-2); font-variant-numeric: tabular-nums; }
</style>
