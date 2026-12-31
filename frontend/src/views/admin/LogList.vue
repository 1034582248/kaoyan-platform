<template>
  <el-card class="page-card">
    <template #header>
      <div class="head">
        <span class="head-title">系统操作日志</span>
        <el-button @click="router.push('/admin/enrollments')">返回考研信息管理</el-button>
      </div>
    </template>
    <el-table :data="records" v-loading="loading" border size="small" style="width: 100%" class="admin-table">
      <el-table-column prop="id" label="ID" width="64" align="center" />
      <el-table-column prop="username" label="操作人" width="110" show-overflow-tooltip />
      <el-table-column prop="module" label="模块" width="110" />
      <el-table-column prop="operation" label="操作" width="96" />
      <el-table-column prop="detail" label="详情" min-width="320" show-overflow-tooltip />
      <el-table-column prop="createTime" label="时间" width="160">
        <template #default="{ row }"><span class="time-text">{{ fmtTime(row.createTime) }}</span></template>
      </el-table-column>
    </el-table>
    <div class="pager">
      <el-pagination background layout="prev, pager, next, total" :total="total"
        :page-size="pageSize" :current-page="pageNo" @current-change="p => { pageNo = p; load() }" />
    </div>
  </el-card>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import request from '../../api'

const router = useRouter()
const records = ref([])
const total = ref(0)
const pageNo = ref(1)
const pageSize = 15
const loading = ref(false)

function fmtTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 16) : '—'
}

async function load() {
  loading.value = true
  try {
    const data = await request.get('/admin/logs', { params: { pageNo: pageNo.value, pageSize } })
    records.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

onMounted(load)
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
.pager { display: flex; justify-content: flex-end; margin-top: 16px; }
.time-text { color: var(--c-text-2); font-variant-numeric: tabular-nums; }
</style>
