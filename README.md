# 青禾书语 · Qinghe Shuyu

**面向学校的开源机房教学管理系统**

青禾书语把课前准备、课堂教学和课后反馈衔接起来。教师可以在同一套系统里安排机位、组织课堂、发布测评，并根据学生的作答情况调整后续教学。学生通过独立的答题入口完成练习和考试，查看已开放的成绩与反馈。

[功能一览](#功能一览) · [English overview](#english-overview) · [本地开发](#本地开发) · [许可证](#许可证)

## 功能一览

| 教学环节 | 核心功能 | 能解决什么 |
| :--- | :--- | :--- |
| **课前准备** | 班级与学生管理、课表、机房布局、座位编排 | 按排座规则安排学生，锁定指定机位，保存备选方案与历史记录；需要核对时可打开全屏座位图。 |
| **课堂教学** | 随机点名、课堂记录、投屏 | 在课堂界面组织互动，记录课堂情况，将适合展示的内容投到教室大屏。 |
| **练习与考试** | 题库导入、组卷、发布、在线答题 | 教师按班级发布练习或限时考试；学生从独立入口答题，交卷后按教师设置查看反馈。 |
| **课后反馈** | 答卷回看、成绩分析、课后跟进 | 教师可以回看学生答卷、查看逐题表现与班级成绩，记录需要跟进的问题。 |

## English overview

**Qinghe Shuyu** is an open-source teaching management system for school computer labs. It supports the full teaching cycle, from preparing a room and seating plan to running a lesson, assigning assessments, and reviewing how students did.

- **Before class:** Manage class rosters, timetables, and lab layouts. Set seating rules, lock specific workstations, save alternative plans, and preview the seat map in full screen.
- **During class:** Use random student selection, keep lesson records, and present classroom content on a shared display.
- **Practice and exams:** Import questions, assemble assessments, and assign practice or timed exams by class. Students use a dedicated portal to submit answers and view feedback when it is released.
- **After class:** Review submissions, analyze scores and performance by question, and record follow-up actions.

## 本地开发

**技术栈**：Vue 3、TypeScript、Vite、Element Plus · Java 17、Spring Boot、MyBatis-Plus · MySQL。

**环境要求**：Java 17、Maven 3.9+、Node.js 22.12+、MySQL 5.7.8+。

1. 创建一个空的 MySQL 数据库（例如 `lab_manager`），并使用独立应用账号。先导入 [基础表结构](database/schema_mysql57.sql)，再导入[排座工作区表结构](database/migrations/seating_workspaces_mysql57.sql)。不要将这些初始化脚本导入生产库。
2. 为后端进程配置 `DB_NAME`、`DB_USERNAME`、`DB_PASSWORD`，首次启动时设置至少 10 字符的 `ADMIN_PASSWORD`。MySQL 默认使用 `127.0.0.1:3306`，可以通过 `DB_HOST`、`DB_PORT` 调整。使用排座同步等加密功能时，还需配置 `SUPPORT_KEY`（随机 32 字节，Base64 编码），并在仓库外妥善备份。
3. 在 `backend/` 运行 `mvn spring-boot:run`。另开终端，在 `frontend/` 运行 `npm ci`、`npm run dev`，再访问 [本地开发页面](http://127.0.0.1:5173)。如调整后端端口，请同步设置前端的 `API_PROXY`。
4. 需要构建时，在 `backend/` 运行 `mvn package`，在 `frontend/` 运行 `npm run build`。

## 公开版与许可证

本仓库不包含生产配置、密钥、学生账号、教学记录或数据库备份。公开版使用内置的页内发布引导，不依赖可选的 Intro.js 聚焦引导。

项目原创代码采用 [MIT 许可证](LICENSE)。第三方依赖及随附资源保留各自的许可证；例如，Noto Sans SC 使用 SIL Open Font License，JSZip 的许可证[随源码提供](frontend/src/vendor/jszip-LICENSE.md)。MIT 不授予青禾书语名称或标识的商标使用权。

---

我们希望技术替教师减轻重复操作，让教师有更多时间关注学生的理解、进步与成长。

*Laying the foundation for every student's lifelong development.*

**为学生终生发展奠基！**
