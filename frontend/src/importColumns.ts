export type ImportKind = 'students' | 'classes' | 'timetable';
export interface ImportColumn {
  key: string;
  label: string;
  required: boolean;
}
export const importNames: Record<ImportKind, string> = {
  students: '学生名单',
  classes: '班级名单',
  timetable: '学期课表',
};
export const importColumns: Record<ImportKind, ImportColumn[]> = {
  students: [
    { key: 'studentNo', label: '学号', required: false },
    { key: 'name', label: '姓名', required: true },
    { key: 'classNumber', label: '班内序号', required: false },
  ],
  classes: [
    { key: 'code', label: '班级编码', required: false },
    { key: 'name', label: '班级名称', required: true },
    { key: 'grade', label: '年级', required: false },
  ],
  timetable: [
    { key: 'classCode', label: '班级', required: true },
    { key: 'courseCode', label: '课程', required: true },
    { key: 'weekday', label: '星期', required: true },
    { key: 'periodNo', label: '节次', required: true },
    { key: 'roomCode', label: '上课地点', required: true },
    { key: 'startWeek', label: '开始周', required: true },
    { key: 'endWeek', label: '结束周', required: true },
    { key: 'weekPattern', label: '单双周', required: false },
  ],
};
