import exampleImage from '../assets/diagram-voice-paper.png';
import { diagramScale, type AnswerQuestion } from './answerModel';

const material = [
  '五、实践题（每题 15 分，共 15 分）',
  '（一）材料：说说话就可以控制智能电灯、智能窗帘、电视等家用电器。利用物联网设备和语音识别技术，我们可以搭建简单的智能家居物联网系统，实现对家庭各类电器的物联网远程控制。利用物联网系统实现远程语音控制智能电灯开关的基本过程如下：',
  '（1）采集：输入语音指令。',
  '（2）上传：将指令上传到物联网平台。',
  '（3）处理：物联网平台分析处理数据。',
  '（4）下发：物联网平台将控制指令下发到控制端。',
  '（5）控制：智能电灯控制模块接收指令并执行控制操作，开关电灯。',
  '请你仔细阅读材料，完善示意图。',
];

const sourceSlots = [
  [136, 81, 32, 34],
  [188, 137, 32, 33],
  [197, 223, 32, 33],
];

export function voicePaperExample(
  image: string,
): Pick<
  AnswerQuestion,
  'image' | 'diagram' | 'prompt' | 'options' | 'correct' | 'score' | 'explanation'
> {
  return {
    image,
    prompt: material.join('\n'),
    options: [
      { id: 'upload', text: '上传' },
      { id: 'send', text: '下发' },
      { id: 'collect', text: '采集' },
    ],
    correct: ['collect', 'upload', 'send'],
    score: 15,
    explanation:
      '先采集语音指令，再上传至物联网平台。平台处理后下发控制指令，最后由智能电灯控制模块执行。',
    diagram: {
      layout: 'paper',
      slots: sourceSlots.map(([x, y, width, height], index) => ({
        id: `slot-${index + 1}`,
        x: Math.round((x * diagramScale) / 295),
        y: Math.round((y * diagramScale) / 290),
        width: Math.round((width * diagramScale) / 295),
        height: Math.round((height * diagramScale) / 290),
        points: 5,
      })),
    },
  };
}

export { exampleImage };
