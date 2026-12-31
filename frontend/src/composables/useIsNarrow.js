import { onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * 响应式布局断点判断（仅用于展示层：固定列 / 描述列表列数等）。
 * 默认与样式断点保持一致：<= 768px 视为窄屏。
 */
export function useIsNarrow(query = '(max-width: 768px)') {
  const isNarrow = ref(typeof window !== 'undefined' && window.matchMedia(query).matches)
  let mq = null
  const onChange = (e) => { isNarrow.value = e.matches }
  onMounted(() => {
    mq = window.matchMedia(query)
    isNarrow.value = mq.matches
    if (mq.addEventListener) mq.addEventListener('change', onChange)
    else mq.addListener(onChange)
  })
  onBeforeUnmount(() => {
    if (!mq) return
    if (mq.removeEventListener) mq.removeEventListener('change', onChange)
    else mq.removeListener(onChange)
  })
  return isNarrow
}
