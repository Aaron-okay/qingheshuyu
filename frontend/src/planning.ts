export type Policy = 'mixed' | 'central' | 'teacher';
export type Grant = { id: string; username: string; display_name: string; class_id: string };
export type PlanRow = {
  teacherUsername: string;
  classCode: string;
  courseCode: string;
  roomCode: string;
  weekday: number | string;
  periodNo: number | string;
  startWeek: number | string;
  endWeek: number | string;
  weekPattern: string;
  selectedWeeks?: number[];
};
export type Draft = { version: number; rows: PlanRow[] };
export type Planning = { mode: Policy; teachers: Grant[]; draft: Draft };
