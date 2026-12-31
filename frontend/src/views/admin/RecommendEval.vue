<template>
  <el-card class="page-card">
    <template #header><span>推荐算法离线评测与消融实验</span></template>

    <el-alert type="info" :closable="false" class="mb12" show-icon
      title="采用留一法（Leave-One-Out）：对每个收藏数 ≥2 的用户逐一隐藏一条收藏作为真值，用剩余行为重新生成推荐并统计指标" />

    <el-form :inline="true" class="filter-form eval-filter">
      <el-form-item label="K 值" style="width: 150px">
        <el-input-number v-model="k" :min="1" :max="20" />
      </el-form-item>
      <el-form-item class="filter-actions">
        <el-button type="primary" :loading="loading" @click="runAblation">运行消融实验</el-button>
      </el-form-item>
    </el-form>

    <el-table :data="rows" v-loading="loading" border size="small" style="width: 100%" class="admin-table metric-table">
      <el-table-column prop="model" label="模型" min-width="240" />
      <el-table-column prop="samples" label="评测样本数" width="110" align="center" />
      <el-table-column label="Precision@K" width="130" align="center">
        <template #default="{ row }">{{ row.precisionAtK }}</template>
      </el-table-column>
      <el-table-column label="Recall@K" width="110" align="center">
        <template #default="{ row }">{{ row.recallAtK }}</template>
      </el-table-column>
      <el-table-column label="NDCG@K" width="110" align="center">
        <template #default="{ row }">{{ row.ndcgAtK }}</template>
      </el-table-column>
      <el-table-column label="覆盖率" width="100" align="center">
        <template #default="{ row }">{{ row.coverage }}</template>
      </el-table-column>
      <el-table-column label="多样性" width="100" align="center">
        <template #default="{ row }">{{ row.diversity }}</template>
      </el-table-column>
    </el-table>

    <div v-if="rows.length" class="mt12 text-secondary metric-note">
      指标口径：Precision@K = 命中数 / K；Recall@K = 命中数 / 真值数（真值数为 1）；
      NDCG@K 按命中位置折损；覆盖率 = 被推荐的院校数 / 院校总数；多样性 = 推荐列表内两两院校（地区、层次）差异度均值。
      样本量较小时指标仅作趋势参考，建议积累更多真实行为数据后再做结论。
    </div>
  </el-card>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import request from '../../api'

const k = ref(5)
const rows = ref([])
const loading = ref(false)

async function runAblation() {
  loading.value = true
  try {
    const data = await request.get('/admin/recommend/ablation', { params: { k: k.value } })
    rows.value = data.rows
  } finally {
    loading.value = false
  }
}

onMounted(runAblation)
</script>

<style scoped>
.mb12 { margin-bottom: 12px; }
.mt12 { margin-top: 12px; font-size: 13px; line-height: 1.8; }
.eval-filter { margin-bottom: 14px; }
.metric-table :deep(td.el-table__cell) { font-variant-numeric: tabular-nums; }
.metric-note {
  margin-top: 14px;
  padding: 12px 14px;
  border-radius: var(--radius-md);
  background: #f8fafc;
  border: 1px solid var(--c-border-soft);
  color: var(--c-text-2);
  line-height: 1.85;
}
</style>
