<template>
  <div class="intent-page">
    <el-card class="page-card intent-card">
      <template #header><span>报考意向 · 成绩与偏好输入</span></template>

      <div class="intent-banner">
        <div class="banner-icon">
          <el-icon :size="20"><EditPen /></el-icon>
        </div>
        <div class="banner-text">
          填写目标专业与预估初试成绩后，系统将结合分数匹配度、地区、院校层次、初试科目与报录比，为您生成可解释的院校推荐。
        </div>
      </div>

      <el-form :model="form" :rules="rules" ref="formRef" label-width="130px" size="large" class="intent-form">
        <el-form-item label="目标专业" prop="majorCode">
          <el-select v-model="form.majorCode" placeholder="选择目标专业" class="field">
            <el-option v-for="d in majors" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item label="本科院校">
          <el-input v-model="form.undergradSchool" placeholder="选填" class="field" />
        </el-form-item>
        <el-form-item label="预估初试成绩" prop="predictScore">
          <el-input-number v-model="form.predictScore" :min="0" :max="500" :step="5" class="field field-score" />
          <span class="text-secondary field-hint">按 500 分制填写（政治+英语+数学+专业课）</span>
        </el-form-item>
        <el-form-item label="目标地区">
          <el-select v-model="form.targetRegion" placeholder="不限" clearable class="field">
            <el-option v-for="d in provinces" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item label="期望院校层次">
          <el-select v-model="form.preferLevel" placeholder="不限" clearable class="field">
            <el-option v-for="d in levels" :key="d.dictValue" :label="d.dictLabel" :value="d.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item label="期望初试科目">
          <el-select v-model="form.expectExam" placeholder="不限" clearable class="field">
            <el-option label="408 统考" value="408 计算机学科专业基础" />
            <el-option label="自命题" value="自命题" />
          </el-select>
        </el-form-item>
        <el-form-item class="form-actions">
          <el-button type="primary" :loading="saving" @click="save">保存报考意向</el-button>
          <el-button @click="router.push('/recommend')">去生成推荐 →</el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { EditPen } from '@element-plus/icons-vue'
import request from '../api'

const router = useRouter()
const formRef = ref()
const saving = ref(false)
const provinces = ref([])
const levels = ref([])
const majors = ref([])
const form = reactive({
  majorCode: '', majorName: '', undergradSchool: '', predictScore: 320,
  targetRegion: '', preferLevel: '', expectExam: ''
})
const rules = {
  majorCode: [{ required: true, message: '请选择目标专业', trigger: 'change' }],
  predictScore: [{ required: true, message: '请填写预估初试成绩', trigger: 'change' }]
}

async function load() {
  const [p, l, m] = await Promise.all([
    request.get('/dicts/province'), request.get('/dicts/level'), request.get('/dicts/major')
  ])
  provinces.value = p
  levels.value = l
  majors.value = m
  const intent = await request.get('/intent')
  if (intent) {
    Object.assign(form, {
      majorCode: intent.majorCode || '',
      majorName: intent.majorName || '',
      undergradSchool: intent.undergradSchool || '',
      predictScore: intent.predictScore ?? 320,
      targetRegion: intent.targetRegion || '',
      preferLevel: intent.preferLevel || '',
      expectExam: intent.expectExam || ''
    })
  }
}

async function save() {
  await formRef.value.validate()
  const major = majors.value.find(m => m.dictValue === form.majorCode)
  saving.value = true
  try {
    await request.post('/intent', { ...form, majorName: major ? major.dictLabel.split(' ')[1] || form.majorName : form.majorName })
    ElMessage.success('报考意向已保存')
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.intent-page {
  max-width: 980px;
  margin: 0 auto;
}
.intent-banner {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 14px 16px;
  margin-bottom: 22px;
  border-radius: var(--radius-md);
  background: #f1f6ff;
  border: 1px solid #dbe7fb;
}
.banner-icon {
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: #1d4ed8;
  background: #ffffff;
  border: 1px solid #dbe7fb;
  box-shadow: 0 6px 14px -10px rgba(37, 99, 235, 0.5);
}
.banner-text {
  font-size: 13.5px;
  line-height: 1.75;
  color: #3b5b92;
  padding-top: 4px;
}
.intent-form {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 2px 28px;
}
.intent-form :deep(.el-form-item) { margin-bottom: 20px; }
.intent-form :deep(.el-form-item__label) {
  color: var(--c-text);
  font-weight: 500;
}
.field { width: 100% !important; max-width: 330px; }
.field-score { max-width: 190px; }
.field-hint {
  display: block;
  width: 100%;
  margin-top: 4px;
  line-height: 1.5;
  font-size: 12px;
}
.intent-form .form-actions {
  grid-column: 1 / -1;
  margin-top: 6px;
  margin-bottom: 0;
}
.intent-form .form-actions .el-button { padding: 0 22px; }

@media (max-width: 900px) {
  .intent-form { grid-template-columns: minmax(0, 1fr); gap: 0; }
  .field { max-width: none; }
  .field-score { max-width: 190px; }
  .intent-form .form-actions :deep(.el-form-item__content) { padding-left: 0; }
}
@media (max-width: 640px) {
  .intent-form :deep(.el-form-item) {
    display: flex;
    flex-direction: column;
    align-items: stretch;
  }
  .intent-form :deep(.el-form-item__label) {
    width: auto !important;
    justify-content: flex-start;
    text-align: left;
    margin-bottom: 6px;
    height: auto;
    line-height: 1.5;
  }
  .intent-form :deep(.el-form-item__content) { margin-left: 0 !important; }
  .intent-form .form-actions .el-button { flex: 1; }
}
</style>
