<p align="center">
  <img src="frontend/src/assets/readme/campus.svg" width="100%" alt="青禾书语 · Qinghe Shuyu">
</p>

<p align="center">
  <strong>面向学校的开源机房教学管理系统</strong><br>
  <em>Open-source classroom management for school computer labs</em>
</p>

<p align="center">
  <a href="#classroom">课堂场景</a>　·　<a href="#english">English</a>　·　<a href="#start">本地运行</a>　·　<a href="#source">源码与许可</a>
</p>

课前，教师按机房布局安排座位；上课时，把大字座位图投到屏幕上，学生就能找到自己的机位。练习结束后，教师可以逐题查看全班的作答情况，决定哪些内容需要再讲一遍。

[![青禾云境主题下的座位编排工作区：左侧工具栏、中间机房布局、右侧学生名单](frontend/src/assets/readme/seating.png)](frontend/src/assets/readme/seating.png)

<p align="center"><sub>教师端 · 座位编排　／　青禾云境主题　／　示例班级，使用模拟数据</sub></p>

<details>
<summary><strong>查看投屏效果 · 全屏大字座位图</strong></summary>

[![全屏只读预览：姓名与机位编号分行显示，空位、故障和停用机位有独立标记](frontend/src/assets/readme/fullscreen.png)](frontend/src/assets/readme/fullscreen.png)

预览时可以搜索姓名或机位、放大局部、切换师生视角。预览是只读的，拖动画面不会调换学生座位。

</details>

<a id="classroom"></a>

## 一节机房课，怎样用青禾书语？

**课前 · 安排机位**<br>
按班级和机房调出座位图。需要固定座位的学生可以先锁定机位，再给其余同学排座。教师可以保存备选方案、回看历史记录，也可以换一台设备继续编排。

**课上 · 组织互动**<br>
从课表进入课堂，随机点名、记录课堂表现，把需要全班看到的内容投到大屏。学生用答题编号和个人口令登录，在自己的任务列表里找到练习或考试。

**测评 · 发布任务**<br>
教师可以导入题目、组卷，按班级发布练习或限时考试。成绩和答案何时开放，由教师分别设置。

**课后 · 找到下一课的重点**<br>
从班级成绩看整体情况，再查看逐题表现和个人答卷。全班容易出错的题可以集中讲解，个别学生需要帮助的地方可以记入课后跟进。

<a id="english"></a>

## English overview

**Qinghe Shuyu** helps teachers manage school computer labs, from the first seating plan to the next lesson.

- **Plan the room.** Map workstations, lock assigned seats, compare arrangements, and display a read-only seating chart so students can find their computers.
- **Run a lesson.** Open a class from the timetable, pick students at random, record participation, and share content on the classroom display.
- **Assign work.** Build assessments from a question bank and publish practice sets or timed exams. Students sign in to a dedicated portal to complete their assignments.
- **Review learning.** Compare results across questions, inspect individual submissions, and plan follow-up support. Teachers control when students see scores and answers.

<a id="start"></a>

## 本地运行

需要 **Java 17**、**Maven 3.9+**、**Node.js 22.12+** 和 **MySQL 5.7.8+**。以下步骤用于全新的本地开发环境。

### 1. 获取源码

```sh
git clone https://github.com/Aaron-okay/qingheshuyu.git
cd qingheshuyu
```

### 2. 初始化数据库

创建空库 `lab_manager` 和独立的应用账号。选中空库后，依次导入 [基础表结构](database/schema_mysql57.sql) 和 [排座工作区表结构](database/migrations/seating_workspaces_mysql57.sql)。

> [!WARNING]
> 初始化脚本只用于空库。已有教学数据的环境请勿重复导入。

<details open>
<summary><strong>后端环境变量</strong></summary>

| 变量 | 配置说明 |
| :--- | :--- |
| `DB_NAME` | 数据库名称，默认 `lab_manager` |
| `DB_USERNAME`、`DB_PASSWORD` | 应用访问数据库使用的账号和密码 |
| `DB_HOST`、`DB_PORT` | 默认连接 `127.0.0.1:3306` |
| `ADMIN_USERNAME`、`ADMIN_PASSWORD` | 首次启动创建管理员，账号默认 `admin`，密码至少 10 个字符 |
| `SUPPORT_KEY` | 排座同步等加密功能使用的密钥。将 32 个随机字节编码为 Base64，在仓库外安全保存并备份，重启时复用 |

</details>

### 3. 启动服务

在两个终端中分别从仓库根目录运行：

**终端一 · 后端**

```sh
cd backend
mvn spring-boot:run
```

**终端二 · 前端**

```sh
cd frontend
npm ci
npm run dev
```

打开 [本地教学工作台](http://127.0.0.1:5173)，用初始化时设置的管理员账号登录。

<details>
<summary><strong>端口与构建命令</strong></summary>

前端默认将 `/api` 转发至 `http://127.0.0.1:8080`。如果修改了后端端口，请同步调整前端的 `API_PROXY`。

| 目录 | 构建命令 | 输出目录 |
| :--- | :--- | :--- |
| `frontend/` | `npm run build` | `dist/` |
| `backend/` | `mvn package` | `target/` |

</details>

<a id="source"></a>

## 源码与许可

| 目录 | 内容 |
| :--- | :--- |
| [frontend/](frontend/) | 教师端、学生端与投屏页面 · Vue 3、TypeScript、Vite、Element Plus |
| [backend/](backend/) | 教学业务与接口 · Java 17、Spring Boot、MyBatis-Plus |
| [database/](database/) | MySQL 表结构与迁移脚本 |

公开版使用内置的页内发布引导，不依赖 Intro.js。仓库不包含生产配置、密钥、学生账号、教学记录或数据库备份。

原创代码采用 [MIT 许可证](LICENSE)，不授予青禾书语名称或标识的商标使用权。第三方依赖及资源沿用各自许可，包括 [Noto Sans SC](frontend/public/fonts/noto-sans-sc/LICENSE) 和 [JSZip](frontend/src/vendor/jszip-LICENSE.md)。

---

<p align="center">
  <em>Helping every student build a foundation for lifelong learning.</em>
</p>

<p align="center"><strong>为学生终生发展奠基！</strong></p>
