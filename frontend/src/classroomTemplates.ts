export const behaviorTemplates = [
  { label: '积极发言', type: 'positive', text: '主动举手并清楚说明思路，积极参与课堂讨论。' },
  { label: '帮助同学', type: 'positive', text: '耐心帮助同学完成操作，协作过程中遵守课堂要求。' },
  { label: '提醒后改善', type: 'recovered', text: '经提醒后停止交谈，已回到当前学习任务。' },
  { label: '交谈影响学习', type: 'talking', text: '任务讲解期间持续交谈，影响周围同学学习。' },
  { label: '操作偏离任务', type: 'off_task', text: '电脑操作偏离当前学习任务，已给予具体提醒。' },
  {
    label: '设备使用提醒',
    type: 'device_misuse',
    text: '设备使用方式不符合课堂要求，已说明正确操作方法。',
  },
];
export const correctionTemplates = [
  { label: '订正并说明思路', text: '重新梳理本题知识点，完成订正，并向老师说明解题思路。' },
  { label: '补练同类题', text: '复习相关知识点，完成一道同类练习，再核对错误原因。' },
  { label: '整理操作步骤', text: '重新完成本题操作，记录关键步骤及需要注意的问题。' },
];
export const knowledgePointTemplates = ['文件管理', '信息安全', '程序逻辑', '网络基础'];
export const reviewTemplates = {
  good: ['能按要求完成任务，课堂秩序良好。', '积极参与讨论，组内协作表现良好。'],
  reminded: ['经提醒后恢复学习秩序，能够继续完成任务。', '设备使用问题经说明后已改善。'],
  failed: [
    '多次提醒后仍持续交谈，影响课堂任务开展。',
    '多次提醒后仍进行无关操作，课堂任务无法正常推进。',
  ],
};
