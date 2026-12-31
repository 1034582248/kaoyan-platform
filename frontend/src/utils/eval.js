/**
 * 学科评估字段工具：后端存储结构为「学科代码:档位」，多学科分号分隔（如 0812:A+;0835:B），
 * 兼容历史纯档位值（如 A+，视为 0812 计算机科学与技术）。
 */
const SUBJECT_NAMES = {
  '0812': '计算机科学与技术',
  '0835': '软件工程',
  '0839': '网络空间安全',
  '0854': '电子信息'
}

export function parseEval(raw) {
  if (!raw) return []
  return String(raw)
    .split(';')
    .map(s => s.trim())
    .filter(Boolean)
    .map(seg => {
      const i = seg.indexOf(':')
      if (i < 0) {
        return { code: '0812', grade: seg, name: SUBJECT_NAMES['0812'] }
      }
      const code = seg.slice(0, i).trim()
      return { code, grade: seg.slice(i + 1).trim(), name: SUBJECT_NAMES[code] || `学科 ${code}` }
    })
}

/** 取展示用档位：优先 0812（计算机科学与技术），否则取第一个学科 */
export function evalGradeOf(raw) {
  const list = parseEval(raw)
  const cs = list.find(e => e.code === '0812')
  return (cs || list[0] || {}).grade || ''
}

/** 学科评估标签文案：0812 保持「计算机学科评估 X」口径，其余学科通用展示 */
export function evalTagLabel(entry) {
  if (!entry) return ''
  return entry.code === '0812' ? `计算机学科评估 ${entry.grade}` : `${entry.code} 学科评估 ${entry.grade}`
}

/** 单元格/悬浮 title 用完整文案 */
export function evalFullTitle(raw) {
  return parseEval(raw).map(e => `${e.name}（${e.code}）${e.grade}`).join('；')
}
