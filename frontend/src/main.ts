import { createApp } from 'vue';
import { createRouter, createWebHashHistory } from 'vue-router';
import ElementPlus from 'element-plus';
import zhCn from 'element-plus/es/locale/lang/zh-cn';
import 'element-plus/dist/index.css';
import './style.css';
import './themes.css';
import './interactions.css';
import './liquidGlassTheme.css';
import './cloud4.css';
import './desk4.css';
import './assessment/liquidQuestion.css';
import App from './App.vue';
import { APP_BRAND_NAME } from './brand';

const router = createRouter({
  history: createWebHashHistory(),
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition;
    const separatePage = /^\/(student(?:\/|$)|projection\/|answer-preview$)/;
    if (to.path !== from.path && !separatePage.test(to.path) && !separatePage.test(from.path)) {
      return { left: 0, top: 0 };
    }
    return false;
  },
  routes: [
    {
      path: '/student',
      component: () => import('./pages/StudentAssessmentPortal.vue'),
      meta: { title: '学生答题' },
    },
    {
      path: '/student/answer/:publicationId',
      component: () => import('./pages/StudentAnswerPage.vue'),
      meta: { title: '学生答题' },
    },
    {
      path: '/student/review/:attemptId',
      component: () => import('./pages/StudentAnswerPage.vue'),
      meta: { title: '答卷解析' },
    },
    {
      path: '/student/practice/:freeAttemptId',
      component: () => import('./pages/StudentAnswerPage.vue'),
      meta: { title: '智能练习' },
    },
    {
      path: '/setup',
      component: () => import('./pages/SetupPage.vue'),
      meta: { title: '首次使用向导' },
    },
    {
      path: '/',
      component: () => import('./pages/DashboardPage.vue'),
      meta: { title: '今日课堂' },
    },
    {
      path: '/students',
      component: () => import('./pages/StudentsPage.vue'),
      meta: { title: '班级与学生' },
    },
    {
      path: '/seating',
      component: () => import('./pages/SeatingPage.vue'),
      meta: { title: '座位编排' },
    },
    {
      path: '/layout',
      component: () => import('./pages/LayoutPage.vue'),
      meta: { title: '机房布局' },
    },
    {
      path: '/timetable',
      component: () => import('./pages/TimetablePage.vue'),
      meta: { title: '学期课表' },
    },
    {
      path: '/classroom/:lessonId',
      component: () => import('./pages/ClassroomPage.vue'),
      meta: { title: '课堂管理' },
    },
    {
      path: '/records',
      component: () => import('./pages/RecordsPage.vue'),
      meta: { title: '课堂记录' },
    },
    {
      path: '/followups',
      component: () => import('./pages/FollowupsPage.vue'),
      meta: { title: '课后跟进' },
    },
    {
      path: '/support',
      component: () => import('./pages/SupportPage.vue'),
      meta: { title: '关怀档案' },
    },
    {
      path: '/settings',
      component: () => import('./pages/SettingsPage.vue'),
      meta: { title: '教学设置' },
    },
    {
      path: '/school-times',
      component: () => import('./pages/SchoolTimesPage.vue'),
      meta: { title: '作息设置' },
    },
    {
      path: '/assessment',
      component: () => import('./pages/AssessmentPage.vue'),
      meta: { title: '题库与测评' },
    },
    {
      path: '/teachers',
      component: () => import('./pages/TeacherAccountsPage.vue'),
      meta: { title: '教师管理' },
    },
    {
      path: '/subjects',
      component: () => import('./pages/SubjectsPage.vue'),
      meta: { title: '学科管理' },
    },
    {
      path: '/maintenance',
      component: () => import('./pages/MaintenancePage.vue'),
      meta: { title: '运行与操作记录' },
    },
    {
      path: '/answer-preview',
      component: () => import('./pages/StudentAnswerPage.vue'),
      meta: { title: '信息科技答题' },
    },
    {
      path: '/projection/scores/:id/:token',

      component: () => import('./pages/AssessmentDisplayPage.vue'),
      meta: { title: '成绩大屏' },
    },
    {
      path: '/projection/room/scores',
      component: () => import('./pages/AssessmentDisplayPage.vue'),
      meta: { title: '机房成绩大屏' },
    },
    {
      path: '/projection/:token',
      component: () => import('./pages/ProjectionPage.vue'),
      meta: { title: '课堂投屏' },
    },
  ],
});
router.afterEach((to) => {
  document.title = `${String(to.meta.title ?? '教师工作台')} · ${APP_BRAND_NAME}`;
});
router.onError((error) => console.error(error));
const application = createApp(App).use(router).use(ElementPlus, { locale: zhCn });
void router.isReady().then(() => application.mount('#app'));
