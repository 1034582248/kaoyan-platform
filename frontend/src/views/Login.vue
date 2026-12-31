<template>
  <div class="login-wrap">
    <aside class="login-brand">
      <span class="brand-badge"><span class="brand-mark">研</span>考研智选平台</span>
      <h1 class="brand-title">科学择校，<br />让每一分都有价值</h1>
      <p class="brand-sub">考研信息管理 · 院校智能推荐 · 分数线趋势 · 报录比分析</p>
      <ul class="brand-points">
        <li>院校目录、复试线与报录比集中查询</li>
        <li>结合报考意向生成可解释的院校推荐</li>
        <li>多校对比与历年录取趋势可视化</li>
      </ul>
    </aside>
    <section class="login-panel">
      <el-card class="login-card">
        <h2 class="title">考研信息管理与院校智能推荐平台</h2>
        <p class="subtitle">请使用账号登录，继续你的择校分析</p>
        <el-form :model="form" :rules="rules" ref="formRef" label-position="top" size="large">
          <el-form-item label="用户名" prop="username">
            <el-input v-model="form.username" placeholder="请输入用户名" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" type="password" show-password placeholder="请输入密码" @keyup.enter="submit" />
          </el-form-item>
          <el-button type="primary" style="width: 100%" size="large" :loading="loading" @click="submit">登 录</el-button>
          <div class="links">
            <el-link type="primary" @click="router.push('/register')">没有账号？去注册</el-link>
          </div>
        </el-form>
      </el-card>
    </section>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../api'
import { useUserStore } from '../store/user'

const router = useRouter()
const store = useUserStore()
const formRef = ref()
const loading = ref(false)
const form = reactive({ username: '', password: '' })
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

async function submit() {
  await formRef.value.validate()
  loading.value = true
  try {
    const data = await request.post('/auth/login', form)
    store.setLogin(data)
    ElMessage.success('登录成功')
    await goHome()
  } finally {
    loading.value = false
  }
}

/** 跳转首页；若路由懒加载模块加载失败（如开发服务器依赖缓存失效），兜底整页跳转 */
async function goHome() {
  try {
    await router.push('/home')
  } catch (e) {
    console.error('路由跳转失败，改用整页跳转', e)
    window.location.href = '/home'
  }
}
</script>
