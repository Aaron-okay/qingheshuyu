<p align="center">
  <img src="frontend/src/assets/readme/campus.svg" width="100%" alt="青禾书语">
</p>

<p align="center"><strong>面向学校的开源机房教学管理系统</strong></p>

<p align="center">
  <a href="#classroom">课堂实景</a>　·　<a href="#practice">题库与答题</a>　·　<a href="#analysis">学情分析</a>　·　<a href="#start">本地运行</a>　·　<a href="#source">源码与许可</a>
</p>

青禾书语把课表、机位和课堂任务放在同一个工作台上。教师可以在课前排好座位，课上投屏点名、发布练习，课后根据答卷决定哪些题值得全班一起讲，哪些学生需要单独跟进。

<p align="center"><sub>以下均为实际界面截图，班级、姓名、题目及成绩均为模拟数据。点击图片可查看原图。</sub></p>

### 5.3 · 自主学习中心

**开放题源**　在「题库管理 → 我的题库」按科目、章节、知识点筛选并勾选单选、判断或排序题，在「自主学习 · 授权与分析」中选择班级、设置开放时间。年级快捷选择只选中当前可管理班级。修改原题后需重新授权。撤销只影响新的授权抽题，不撤回历史练习或已开始的答卷。

**整卷难度**　在练习或考试的智能组卷中选择不限、入门、基础、标准、提高或挑战。各档显示当前可用题量，自动配题和讲评目标沿用选择。可逐行调整，不足时先调整配额再生成。

**学生自主学习**　在「复习 → 自主学习」按章节、知识点、题型和难度练习，也可选每日一练、智能推荐、错题、收藏或限时模拟。推荐优先考虑最近未答对的题目及相关知识点。自主成绩独立记录，教师可以在授权面板查看本班近 7 天学习情况。

> 题源默认不开放。新抽题根据题库编号排除已关联考试或考试草稿的题目，不能识别重新录入的同内容题目。已对学生公开的题目不应作为保密考题再次使用。

### 5.2 · 从答卷到下一次练习

**教师**　在「学情分析」选择测评，按章节查看知识点和学生热力图。选择需要讲评的知识点，可查看对应题目、导出不含学生姓名的班级摘要，或设为组卷目标。在同一页面会话的「智能组卷」中选择“使用讲评目标”，系统按可用题型均衡分配最多 10 题。预览并确认后再发布。

**学生**　在「成长中心」查看优先巩固的知识点、复盘原题、导出个人成长档案。点击“专项练习”可以调整题量、难度与题型。可使用老师授权的题目，以及分配给自己的、已结束且开放分数与解析的常规练习。

> 热力图基于当前测评中已判分的答卷，未答计入分母，待批改和未交卷不计入。单次测评的正确率不代表长期掌握水平。

### 5.1 · 一节课里的实时协作

| 时机 | 教师与学生可以做什么 |
| :--- | :--- |
| 开课前 | 查看故障机位和未结束的课堂，按排座规则轮换，保留已锁定机位。 |
| 课堂中 | 教师在座位、课堂、考试和设备视图间切换。学生可在学习首页或答题页举手、反馈任务完成，教师按等待时间定位、接单、解决。临时换座仅影响本节地图与投屏。 |
| 考试中 | 已打开的考卷断网后可继续编辑。当前标签页暂存未确认的改动，重连后逐题核对；同一题有不同答案时由学生选择。待同步时不可交卷。 |
| 大屏上 | 可切换抽答聚焦和限时讨论。求助队列、连接状态、考试进度仅在教师端展示。 |

> 课堂地图约每 4 秒刷新，在线表示最近 45 秒收到学生页面的连接信号，不代表实际出勤。设备状态来自维护登记。考试截止时间以服务器为准，未同步的答案请在截止前恢复网络并确认保存；不要关闭标签页或清除浏览器数据。

<a id="classroom"></a>

## 教师首页 · 从今天的课表开始

下一节是哪个班、在哪间机房、名单和座位是否已准备好，打开首页就能核对。教师可以直接开始上课，也可以先查看座位或处理上次课留下的跟进任务。

[![教师首页：下一节课、课前准备清单和今日安排](frontend/src/assets/readme/home.png)](frontend/src/assets/readme/home.png)

### 座位编排与课堂投屏

| 座位编排 | 课堂投屏 |
| :--- | :--- |
| [![座位编排：机房布局、学生名单与故障机位](frontend/src/assets/readme/seating.png)](frontend/src/assets/readme/seating.png) | [![课堂投屏：全班座位图与本轮抽答名单](frontend/src/assets/readme/display.png)](frontend/src/assets/readme/display.png) |
| 先锁定需要固定的机位，再为其他学生排座。可以保存备选方案，换设备继续编排。 | 大屏显示姓名和机位编号。随机点名后，本轮抽答名单显示在座位图旁。 |

<details>
<summary><strong>展开查看全屏大字座位图</strong></summary>

[![全屏预览：姓名、机位编号和设备状态](frontend/src/assets/readme/fullscreen.png)](frontend/src/assets/readme/fullscreen.png)

按姓名或机位搜索，双击放大局部，也可以切换教师和学生视角。预览是只读的，拖动画面不会调换座位。

</details>

<a id="practice"></a>

## 题库与答题 · 同一份练习的两个视角

| 教师端 · 题库管理 | 学生端 · 在线答题 |
| :--- | :--- |
| [![教师题库：按章节浏览题目、筛选题型和难度](frontend/src/assets/readme/bank.png)](frontend/src/assets/readme/bank.png) | [![学生答题：选择答案、标记题目与查看答题进度](frontend/src/assets/readme/answer.png)](frontend/src/assets/readme/answer.png) |
| 按章节管理题目，支持批量导入和同科共享。选题组卷后，可按班级发布练习或限时考试。 | 学生用答题编号和个人口令登录。答题卡标明已答、未答和已标记的题目，便于交卷前检查。 |

<a id="analysis"></a>

## 学情分析 · 决定下一节课讲什么

示例班级的 24 名学生都已交卷。教师可以先看成绩分布，再按知识点查看答题情况。需要了解具体错因时，可以回到个人答卷，记录后续辅导要点。

[![学情分析：交卷进度、平均分、成绩等级、分数分布和知识点答题情况](frontend/src/assets/readme/analysis.png)](frontend/src/assets/readme/analysis.png)

教师可以分别设置成绩与答案的开放时间，学生在个人页面查看已开放的反馈。

---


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

<p align="center"><strong>为学生终生发展奠基！</strong></p>
