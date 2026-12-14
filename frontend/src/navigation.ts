import type { Component } from 'vue';
import {
  Activity,
  Armchair,
  BookOpen,
  CalendarDays,
  ClipboardList,
  GraduationCap,
  KeyRound,
  LayoutGrid,
  ListChecks,
  Monitor,
  PlayCircle,
  Settings,
  ShieldCheck,
  SquareCheck,
  Users,
} from 'lucide-vue-next';

const assessmentTabs = ['questions', 'publications', 'access', 'records', 'preview'] as const;
export type AssessmentTab = (typeof assessmentTabs)[number];
export function assessmentTab(value: unknown): AssessmentTab {
  return assessmentTabs.find((tab) => tab === value) ?? 'questions';
}

export type TeacherMenuItem = {
  path: string;
  label: string;
  icon: Component;
  tab?: AssessmentTab;
  permission?: 'admin' | 'support';
};
export const teacherHome: TeacherMenuItem = { path: '/', label: '今日课堂', icon: LayoutGrid };
export const teacherMenu = [
  {
    label: '课堂管理',
    items: [
      { path: '/timetable', label: '学期课表', icon: CalendarDays },
      { path: '/records', label: '课堂记录', icon: ClipboardList },
      { path: '/followups', label: '课后跟进', icon: SquareCheck },
    ],
  },
  {
    label: '班级与机房',
    items: [
      { path: '/students', label: '班级与学生', icon: Users },
      { path: '/seating', label: '座位编排', icon: Armchair },
      { path: '/layout', label: '机房布局', icon: Monitor, permission: 'admin' },
      { path: '/support', label: '关怀档案', icon: ShieldCheck, permission: 'support' },
    ],
  },
  {
    label: '题库与测评',
    items: [
      { path: '/assessment', tab: 'questions', label: '题库管理', icon: BookOpen },
      { path: '/assessment', tab: 'publications', label: '发布练习 / 考试', icon: GraduationCap },
      { path: '/assessment', tab: 'records', label: '答题记录与分析', icon: ListChecks },
      { path: '/assessment', tab: 'access', label: '学生答题账号', icon: KeyRound },
      { path: '/assessment', tab: 'preview', label: '答题示例体验', icon: PlayCircle },
    ],
  },
  {
    label: '系统设置',
    items: [
      { path: '/settings', label: '教学设置', icon: Settings },
      { path: '/school-times', label: '作息设置', icon: CalendarDays, permission: 'admin' },
      { path: '/teachers', label: '教师管理', icon: Users, permission: 'admin' },
      { path: '/subjects', label: '学科管理', icon: BookOpen, permission: 'admin' },
      { path: '/maintenance', label: '运行与日志', icon: Activity, permission: 'admin' },
      { path: '/setup', label: '首次使用向导', icon: ListChecks, permission: 'admin' },
    ],
  },
] satisfies { label: string; items: TeacherMenuItem[] }[];

export function menuHref(item: TeacherMenuItem) {
  return item.tab && item.tab !== 'questions' ? `${item.path}?tab=${item.tab}` : item.path;
}
