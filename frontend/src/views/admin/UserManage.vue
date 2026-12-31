<template>
  <el-card class="page-card">
    <template #header><span>用户管理 · 角色调整 / 重置密码</span></template>

    <el-form :inline="true" class="filter-form admin-filter">
      <el-form-item label="用户名" style="width: 240px">
        <el-input v-model="query.keyword" placeholder="用户名" clearable @keyup.enter="search" />
      </el-form-item>
      <el-form-item class="filter-actions">
        <el-button type="primary" @click="search">查 询</el-button>
        <el-button @click="reset">重 置</el-button>
      </el-form-item>
    </el-form>

    <el-table :key="isNarrow ? 'narrow' : 'wide'" :data="records" v-loading="loading" border size="small" style="width: 100%" class="admin-table">
      <el-table-column prop="id" label="ID" width="56" align="center" />
      <el-table-column prop="username" label="用户名" min-width="140" show-overflow-tooltip />
      <el-table-column prop="nickname" label="昵称" min-width="140" show-overflow-tooltip />
      <el-table-column label="角色" width="116" align="center">
        <template #default="{ row }">
          <el-tag :type="row.role === 'ADMIN' ? 'danger' : 'info'" size="small">
            {{ row.role === 'ADMIN' ? '管理员' : '普通用户' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="注册时间" width="160">
        <template #default="{ row }"><span class="time-text">{{ fmtTime(row.createTime) }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="200" :fixed="isNarrow ? false : 'right'">
        <template #default="{ row }">
          <el-button size="small" type="primary" link @click="toggleRole(row)">
            {{ row.role === 'ADMIN' ? '设为普通用户' : '设为管理员' }}
          </el-button>
          <el-button size="small" type="warning" link @click="resetPwd(row)">重置密码</el-button>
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
import { ElMessage, ElMessageBox } from 'element-plus'
import request from '../../api'
import { useIsNarrow } from '../../composables/useIsNarrow'

const isNarrow = useIsNarrow()

const records = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '' })

function fmtTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 16) : '—'
}

function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, { pageNo: 1, keyword: '' }); load() }

async function load() {
  loading.value = true
  try {
    const params = { pageNo: query.pageNo, pageSize: query.pageSize }
    if (query.keyword) params.keyword = query.keyword
    const data = await request.get('/admin/users', { params })
    records.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

async function toggleRole(row) {
  const role = row.role === 'ADMIN' ? 'USER' : 'ADMIN'
  await ElMessageBox.confirm(`确认将用户「${row.username}」的角色调整为 ${role}？`, '角色调整', { type: 'warning' })
  await request.put(`/admin/users/${row.id}/role`, { role })
  ElMessage.success('角色已调整')
  load()
}

async function resetPwd(row) {
  const { value } = await ElMessageBox.prompt(
    `为用户「${row.username}」设置新密码（至少 8 位）`, '重置密码',
    { inputPattern: /^.{8,30}$/, inputErrorMessage: '密码长度需为 8-30 位' })
  await request.put(`/admin/users/${row.id}/password`, { newPassword: value })
  ElMessage.success('密码已重置')
}

onMounted(load)
</script>

<style scoped>
.pager { display: flex; justify-content: flex-end; margin-top: 16px; }
.time-text { color: var(--c-text-2); font-variant-numeric: tabular-nums; }
</style>
