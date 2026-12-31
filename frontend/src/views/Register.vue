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
        <h2 class="title">注册新用户</h2>
        <p class="subtitle">注册成功后自动登录，并进入报考意向填写</p>
        <el-form :model="form" :rules="rules" ref="formRef" label-position="top" size="large">
          <el-form-item label="用户名" prop="username">
            <el-input v-model="form.username" placeholder="3-20 位字符" />
          </el-form-item>
          <el-form-item label="昵称">
            <el-input v-model="form.nickname" placeholder="选填" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" type="password" show-password placeholder="6-30 位字符" />
          </el-form-item>
          <el-form-item label="确认密码" prop="confirm">
            <el-input v-model="form.confirm" type="password" show-password placeholder="再次输入密码" />
          </el-form-item>
          <el-button type="primary" style="width: 100%" size="large" :loading="loading" @click="submit">注 册</el-button>
          <div class="links">
            <el-link type="primary" @click="router.push('/login')">已有账号？去登录</el-link>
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
const form = reactive({ username: '', nickname: '', password: '', confirm: '' })
const rules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 3, max: 20, message: '长度 3-20 位', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 30, message: '长度 6-30 位', trigger: 'blur' }
  ],
  confirm: [
    {
      validator: (r, v, cb) => (v === form.password ? cb() : cb(new Error('两次输入的密码不一致'))),
      trigger: 'blur'
    }
  ]
}

async function submit() {
  await formRef.value.validate()
  loading.value = true
  try {
    const data = await request.post('/auth/register', {
      username: form.username,
      password: form.password,
      nickname: form.nickname
    })
    store.setLogin(data)
    ElMessage.success('注册成功，已自动登录')
    try {
      await router.push('/intent')
    } catch (e) {
      console.error('路由跳转失败，改用整页跳转', e)
      window.location.href = '/intent'
    }
  } finally {
    loading.value = false
  }
}
</script>
