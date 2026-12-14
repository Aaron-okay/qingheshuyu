export const spotlightPrompts = {
  'template-download': {
    phase: '第 1 步 · 准备模板',
    title: '下载中文题目模板',
    description:
      '点击「下载模板」，保留中文表头，把示例行替换成自己的题目。已有模板，可选「我已有模板」。',
  },
  'import-entry': {
    phase: '第 2 步 · 预览并导入',
    title: '导入填写好的题目',
    description: '填写完成后，点击「批量导入」。先在窗口里预览，确认无误后再保存到题库。',
  },
  'import-file': {
    phase: '第 2 步 · 预览并导入',
    title: '上传文件并查看预览',
    description: '将填写好的文件拖到这里，或点「选择文件并预览」。预览只检查内容，不会保存题目。',
  },
  'import-visibility': {
    phase: '第 2 步 · 预览并导入',
    title: '先确认科目和共享范围',
    description:
      '共享给同科教师时必须选择科目。如果还没有可选科目，可以取消共享，仅保存到个人题库。',
  },
  'import-confirm': {
    phase: '第 2 步 · 预览并导入',
    title: '核对预览后再入库',
    description:
      '检查题型、题干和分值，确认无误后再导入。若有失败行，可只保存通过的题目，下载失败行修正后再上传。',
  },
  'import-repair': {
    phase: '第 2 步 · 预览并导入',
    title: '只修正失败的行',
    description:
      '查看下方的行号和原因，下载失败行后修改原有内容，不改原始行号。修正后重新上传修正表。',
  },
  'publish-entry': {
    phase: '第 3 步 · 组卷并预览',
    title: '创建练习或考试',
    description:
      '题目已导入。点击「发布练习 / 考试」打开组卷窗口，先设置任务，再选题和预览。此时不会发布。',
  },
  'publish-resume': {
    phase: '第 4 步 · 核对并发布',
    title: '重新打开组卷窗口',
    description:
      '点击「发布练习 / 考试」重新打开组卷窗口。可以选用已保存的草稿；未保存的修改不会恢复。',
  },
  'publish-no-class': {
    phase: '发布条件',
    title: '发布前需要一个任教班级',
    description:
      '先确认当前学期是否正确。如果已经选对学期，请联系管理员分配任教班级。已导入的题目会保留。',
  },
  'publish-preview': {
    phase: '第 3 步 · 组卷并预览',
    title: '预览学生看到的试卷',
    description: '点击「学生视角预览」，核对题干、图片和分值。预览不会保存作答，也不会发布试卷。',
  },
  'publish-review': {
    phase: '第 4 步 · 核对并发布',
    title: '核对发布信息',
    description: '点击「下一步：核对发布」，检查班级、开放时间和学生账号状态。这一步不会发布。',
  },
  'publish-confirm': {
    phase: '第 4 步 · 核对并发布',
    title: '确认无误后发布',
    description:
      '核对班级、开放时间和可登录人数后，点击「确认发布」。发布后，学生可在设定时段内进入作答。',
  },
  'publish-blocked': {
    phase: '第 4 步 · 核对并发布',
    title: '还有班级暂不能发布',
    description:
      '至少有一个班级没有可登录的学生。请返回修改班级，或先在「学生账号」开通账号，再重新核对。',
  },
  'publish-unavailable': {
    phase: '第 4 步 · 核对并发布',
    title: '部分学生暂不可登录',
    description:
      '可先开通学生账号再发布。如果确定继续，请勾选「已了解暂不可登录的人数，仍要发布」。',
  },
} as const;

export type AssessmentSpotlight = keyof typeof spotlightPrompts;

export function spotlightPlacement(key: AssessmentSpotlight) {
  if (['template-download', 'import-entry', 'publish-entry', 'publish-resume'].includes(key))
    return 'bottom';
  if (['import-confirm', 'publish-preview', 'publish-review', 'publish-confirm'].includes(key))
    return 'top';
}
