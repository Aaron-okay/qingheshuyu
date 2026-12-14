# 青禾书语

青禾书语是一套面向学校的开源机房课堂教学管理系统，支持座位编排、课堂互动与投屏、班级管理、题库组卷、在线测评和学情分析。

- **排座与机房**：布局编辑、机位锁定、排座规则、备选方案、历史记录和全屏座位图。
- **课堂与投屏**：课表、点名、课堂记录与大屏展示。
- **题库与测评**：题目导入、组卷发布、学生作答、评分与学情分析。

## 本地开发

环境：Java 17、Maven 3.9+、Node.js 22.12+、MySQL 5.7.8+。

1. 新建一个空的 MySQL 数据库，例如 lab_manager，并使用独立的应用账号。将 database/schema_mysql57.sql 导入该空库，再导入 database/migrations/seating_workspaces_mysql57.sql。不要把这些初始化脚本用于生产库。
2. 为后端进程设置 DB_NAME、DB_USERNAME、DB_PASSWORD；首次启动设置 ADMIN_PASSWORD（至少 10 字符）。本地默认连接 127.0.0.1:3306，可用 DB_HOST、DB_PORT 覆盖。使用云端排座工作区等加密功能时，需设置并妥善备份 SUPPORT_KEY（随机 32 字节，Base64 编码，不要提交到 Git）。
3. 在 backend 目录运行 mvn spring-boot:run；在另一个终端进入 frontend，运行 npm ci 和 npm run dev。打开 http://127.0.0.1:5173，使用本地管理员账号登录。若自定义端口，请同步设置 API_PROXY。
4. 构建产物：后端运行 mvn package；前端运行 npm run build。

## 公开版说明

本仓库不包含生产配置、部署密钥、教学记录、学生账号数据或数据库备份。公开版保留内置页内发布引导，不依赖可选的 Intro.js 聚焦引导。

## 许可证

项目原创代码使用 MIT 许可证。第三方依赖和随附资源保留各自的许可证；例如，Noto Sans SC 使用 SIL Open Font License，JSZip 的随附许可见 frontend/src/vendor/jszip-LICENSE.md。MIT 不授予青禾书语名称或标识的商标使用权。
