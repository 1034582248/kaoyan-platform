<template>
  <div class="home-page">
    <!-- 顶部横幅 -->
    <section class="hero">
      <div class="hero-content">
        <span class="hero-eyebrow">2026 考研 · 择校工作台</span>
        <h1>科学择校，让每一分都有价值</h1>
        <p>考研信息管理 · 院校智能推荐 · 分数线趋势 · 报录比分析</p>
        <el-button type="primary" size="large" round class="hero-cta" @click="router.push('/recommend')">立即生成我的推荐</el-button>
      </div>
      <div class="hero-art" aria-hidden="true">
        <div class="art-panel">
          <div class="art-top">
            <span class="art-dot"></span><span class="art-dot"></span><span class="art-dot"></span>
            <span class="art-pill"></span>
          </div>
          <div class="art-body">
            <div class="art-side">
              <span class="art-menu is-on"></span>
              <span class="art-menu"></span>
              <span class="art-menu"></span>
              <span class="art-menu"></span>
            </div>
            <div class="art-main">
              <div class="art-kpis">
                <div class="art-kpi"><i></i><b></b></div>
                <div class="art-kpi"><i></i><b></b></div>
                <div class="art-kpi"><i></i><b></b></div>
              </div>
              <div class="art-chart">
                <span style="height: 34%"></span>
                <span style="height: 52%"></span>
                <span style="height: 44%"></span>
                <span style="height: 68%"></span>
                <span style="height: 58%"></span>
                <span style="height: 84%"></span>
                <span style="height: 72%"></span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <el-card class="page-card news-card">
      <template #header>
        <div class="card-header">
          <div class="card-heading">
            <span class="card-title">考研资讯</span>
            <span class="card-desc">招考动态、考试大纲与备考参考</span>
          </div>
          <el-radio-group v-model="category" size="small" class="seg-radio" @change="loadNews">
            <el-radio-button value="">全部</el-radio-button>
            <el-radio-button value="招生简章">招生简章</el-radio-button>
            <el-radio-button value="考试大纲">考试大纲</el-radio-button>
            <el-radio-button value="备考指导">备考指导</el-radio-button>
            <el-radio-button value="复试指导">复试指导</el-radio-button>
            <el-radio-button value="调剂信息">调剂信息</el-radio-button>
          </el-radio-group>
        </div>
      </template>
      <el-table :data="news" style="width: 100%" v-loading="loading" class="news-table" @row-click="openNews">
        <el-table-column prop="title" label="标题" min-width="220">
          <template #default="{ row }">
            <el-link type="primary" @click.stop="openNews(row)">{{ row.title }}</el-link>
          </template>
        </el-table-column>
        <el-table-column prop="category" label="分类" width="108">
          <template #default="{ row }"><el-tag size="small">{{ row.category }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="source" label="来源" width="170" />
        <el-table-column prop="publishTime" label="发布时间" width="156">
          <template #default="{ row }"><span class="news-time">{{ fmtTime(row.publishTime) }}</span></template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination background layout="prev, pager, next, total" :total="total"
          :page-size="pageSize" :current-page="pageNo" @current-change="p => { pageNo = p; loadNews() }" />
      </div>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="current?.title" width="680px">
      <p class="text-secondary mb8 news-sub">{{ newsSubtitle }}</p>
      <p class="news-content">{{ current?.content }}</p>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import request from '../api'

const router = useRouter()
const news = ref([])
const total = ref(0)
const pageNo = ref(1)
const pageSize = 8
const category = ref('')
const loading = ref(false)
const dialogVisible = ref(false)
const current = ref(null)

function fmtTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 16) : ''
}

const newsSubtitle = computed(() => {
  const n = current.value
  if (!n) return ''
  const parts = [
    fmtTime(n.publishTime),
    n.source ? `来源：${n.source}` : '',
    n.category ? `分类：${n.category}` : ''
  ].filter(Boolean)
  return parts.join(' · ')
})

async function loadNews() {
  loading.value = true
  try {
    const data = await request.get('/news', { params: { pageNo: pageNo.value, pageSize, category: category.value || undefined } })
    news.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

function openNews(row) {
  request.get(`/news/${row.id}`).then(d => { current.value = d; dialogVisible.value = true })
}

onMounted(loadNews)
</script>

<style scoped>
.home-page { display: flex; flex-direction: column; gap: 18px; }

/* ---------- Hero ---------- */
.hero {
  position: relative;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 32px;
  min-height: 236px;
  padding: 36px 44px;
  border-radius: 20px;
  color: #fff;
  background:
    radial-gradient(560px 320px at 88% 0%, rgba(96, 165, 250, 0.55), transparent 65%),
    radial-gradient(460px 300px at 0% 100%, rgba(45, 212, 191, 0.28), transparent 62%),
    linear-gradient(120deg, #0d2144 0%, #14356c 48%, #1e4fbf 100%);
  box-shadow: 0 22px 46px -26px rgba(13, 33, 68, 0.75);
}
.hero::before {
  content: '';
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(255, 255, 255, 0.05) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.05) 1px, transparent 1px);
  background-size: 42px 42px;
  mask-image: linear-gradient(90deg, rgba(0, 0, 0, 0.55), transparent 78%);
  pointer-events: none;
}
.hero-content { position: relative; z-index: 1; max-width: 560px; }
.hero-eyebrow {
  display: inline-flex;
  align-items: center;
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12px;
  letter-spacing: 1.2px;
  color: #dbeafe;
  background: rgba(255, 255, 255, 0.12);
  border: 1px solid rgba(255, 255, 255, 0.18);
  margin-bottom: 16px;
}
.hero h1 {
  font-size: 30px;
  font-weight: 700;
  letter-spacing: 1.5px;
  line-height: 1.35;
  color: #fff;
  margin-bottom: 10px;
}
.hero p {
  font-size: 14.5px;
  color: #c7d8f4;
  letter-spacing: 0.4px;
  margin-bottom: 24px;
}
.hero-cta {
  height: 42px;
  padding: 0 26px;
  font-size: 14.5px;
  font-weight: 600;
  color: #1d4ed8 !important;
  background: #ffffff !important;
  border-color: #ffffff !important;
  box-shadow: 0 14px 26px -14px rgba(0, 0, 0, 0.55) !important;
}
.hero-cta:hover {
  color: #1d4ed8 !important;
  background: #eef4ff !important;
  border-color: #eef4ff !important;
  transform: translateY(-1px);
}

/* 纯装饰：右侧仪表盘剪影 */
.hero-art { position: relative; z-index: 1; flex: 0 0 340px; height: 190px; }
.art-panel {
  position: absolute;
  right: 6px;
  top: 0;
  width: 300px;
  height: 190px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.22);
  backdrop-filter: blur(6px);
  box-shadow: 0 24px 48px -22px rgba(5, 16, 40, 0.65);
  overflow: hidden;
  transform: rotate(-2deg);
}
.art-top {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.14);
}
.art-dot { width: 7px; height: 7px; border-radius: 50%; background: rgba(255, 255, 255, 0.45); }
.art-pill {
  margin-left: auto;
  width: 64px;
  height: 8px;
  border-radius: 99px;
  background: rgba(255, 255, 255, 0.28);
}
.art-body { display: flex; height: calc(100% - 30px); }
.art-side {
  width: 56px;
  padding: 12px 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  border-right: 1px solid rgba(255, 255, 255, 0.12);
}
.art-menu { height: 7px; border-radius: 99px; background: rgba(255, 255, 255, 0.22); }
.art-menu.is-on { background: #7dd3fc; width: 85%; }
.art-main { flex: 1; padding: 12px 14px; display: flex; flex-direction: column; gap: 10px; }
.art-kpis { display: flex; gap: 8px; }
.art-kpi {
  flex: 1;
  height: 34px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.12);
  padding: 7px 8px;
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.art-kpi i { display: block; height: 5px; width: 55%; border-radius: 99px; background: rgba(255, 255, 255, 0.35); }
.art-kpi b { display: block; height: 7px; width: 78%; border-radius: 99px; background: rgba(255, 255, 255, 0.72); }
.art-chart {
  flex: 1;
  display: flex;
  align-items: flex-end;
  gap: 7px;
  padding: 6px 4px 2px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.18);
}
.art-chart span {
  flex: 1;
  border-radius: 4px 4px 0 0;
  background: linear-gradient(180deg, rgba(147, 197, 253, 0.95), rgba(59, 130, 246, 0.45));
}
.art-chart span:nth-child(6) { background: linear-gradient(180deg, #7dd3fc, rgba(45, 212, 191, 0.55)); }

/* ---------- 资讯卡片 ---------- */
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px 16px;
  flex-wrap: wrap;
}
.card-heading { display: flex; align-items: baseline; gap: 10px; min-width: 0; }
.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--c-ink);
  display: inline-flex;
  align-items: center;
}
.card-title::before {
  content: '';
  display: inline-block;
  width: 4px;
  height: 14px;
  border-radius: 999px;
  margin-right: 10px;
  background: linear-gradient(180deg, #60a5fa, #1d4ed8);
}
.card-desc { font-size: 12.5px; color: var(--c-text-3); font-weight: 400; }
.seg-radio {
  background: #f1f5fa;
  padding: 3px;
  border-radius: 10px;
  display: inline-flex;
  flex-wrap: wrap;
  gap: 2px;
}
.seg-radio :deep(.el-radio-button__inner) {
  border: none !important;
  background: transparent;
  border-radius: 8px !important;
  padding: 6px 13px;
  font-size: 12.5px;
  color: var(--c-text-2);
  box-shadow: none !important;
  font-weight: 500;
}
.seg-radio :deep(.el-radio-button__inner:hover) { color: var(--c-primary); }
.seg-radio :deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) {
  background: #fff;
  color: var(--c-primary);
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.12) !important;
}
.news-table :deep(tbody tr) { cursor: pointer; }
.news-time { color: var(--c-text-2); font-variant-numeric: tabular-nums; }
.news-sub { margin-bottom: 12px; }
.news-content {
  line-height: 1.95;
  text-indent: 2em;
  color: var(--c-text);
  font-size: 14px;
}

@media (max-width: 1100px) {
  .hero-art { display: none; }
  .hero { padding: 32px 32px; }
}
@media (max-width: 768px) {
  .hero { padding: 26px 20px; min-height: 0; border-radius: 16px; }
  .hero h1 { font-size: 23px; }
  .hero p { font-size: 13px; margin-bottom: 18px; }
  .card-desc { display: none; }
  .seg-radio { width: 100%; }
}
</style>
