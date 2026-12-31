<template>
  <div class="compare-page">
    <el-card class="page-card">
      <template #header>
        <div class="head">
          <span>院校对比（2-4 所）</span>
          <el-button type="primary" :disabled="compareList.length < 2" :loading="loading" @click="doCompare">开始对比</el-button>
        </div>
      </template>

      <div class="compare-tip">
        <span class="tip-dot"></span>
        在院校列表、院校详情或推荐结果中点击“加入对比”即可加入清单（最多 4 所，本地暂存）
      </div>

      <div class="chips" v-if="chips.length">
        <el-tag v-for="c in chips" :key="c.id" closable size="large" class="chip" @close="removeChip(c.id)">
          {{ c.name }}
        </el-tag>
      </div>

      <el-empty v-if="!result && chips.length < 2" description="至少选择 2 所院校进行对比" />

      <div v-if="result" class="compare-table-wrap">
        <el-table :key="isNarrow ? 'narrow' : 'wide'" :data="result.rows" border style="width: 100%" v-loading="loading" class="compare-table">
          <el-table-column prop="label" label="对比项" width="160" :fixed="isNarrow ? false : 'left'">
            <template #default="{ row }"><span class="row-label">{{ row.label }}</span></template>
          </el-table-column>
          <el-table-column v-for="s in result.schools" :key="s.id" :label="s.name" min-width="200">
            <template #default="{ row }">{{ row.values[String(s.id)] }}</template>
          </el-table-column>
        </el-table>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import request from '../api'
import { useIsNarrow } from '../composables/useIsNarrow'

const isNarrow = useIsNarrow()

const compareList = ref(JSON.parse(localStorage.getItem('compareList') || '[]'))
const result = ref(null)
const loading = ref(false)
const chips = ref([])

async function loadChips() {
  if (compareList.value.length === 0) {
    chips.value = []
    return
  }
  // 借助对比接口返回的 schools 补齐名称
  const data = await request.post('/compare', { schoolIds: compareList.value })
  chips.value = data.schools.map(s => ({ id: s.id, name: s.name }))
  result.value = data
}

function removeChip(id) {
  compareList.value = compareList.value.filter(x => x !== id)
  localStorage.setItem('compareList', JSON.stringify(compareList.value))
  chips.value = chips.value.filter(c => c.id !== id)
  result.value = compareList.value.length >= 2 ? null : result.value
  if (compareList.value.length === 0) {
    result.value = null
  }
}

async function doCompare() {
  loading.value = true
  try {
    const data = await request.post('/compare', { schoolIds: compareList.value })
    result.value = data
    chips.value = data.schools.map(s => ({ id: s.id, name: s.name }))
  } finally {
    loading.value = false
  }
}

onMounted(loadChips)
</script>

<style scoped>
.head { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.compare-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  margin-bottom: 16px;
  border-radius: var(--radius-md);
  background: #f1f6ff;
  border: 1px solid #dbe7fb;
  color: #3b5b92;
  font-size: 13px;
  line-height: 1.6;
}
.tip-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #3b82f6;
  flex-shrink: 0;
  box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.15);
}
.chips { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 16px; }
.chip { margin: 0; }
.compare-table-wrap { margin-top: 4px; }
.compare-table :deep(.row-label) { font-weight: 600; color: var(--c-ink); }
.compare-table :deep(td.el-table__cell) { vertical-align: top; line-height: 1.65; }
.compare-table :deep(td:first-child .cell) { background: #f8fafc; }
</style>
