export type Identifier = string;
export type CatalogFormKind = 'term' | 'class' | 'course' | 'room';
export interface SetupStep {
  key: string;
  title: string;
  complete: boolean;
  detail: string;
}
export interface SetupProgress {
  steps: SetupStep[];
  completed: number;
  total: number;
  complete: boolean;
}
export interface LayoutTemplate {
  key: string;
  name: string;
  description: string;
  defaultRows: number;
  defaultColumns: number;
  minimumColumns: number;
}
export interface LayoutPreview {
  templateKey: string;
  rows: number;
  columns: number;
  width: number;
  height: number;
  items: LayoutItem[];
  seatCount: number;
}
export interface CurrentUser {
  id: number;
  username: string;
  displayName: string;
  role: 'admin' | 'teacher' | 'student';
  canManageSupport: boolean;
  mustChangePassword?: boolean;
}
export interface Term {
  id: Identifier;
  code: string;
  name: string;
  starts_on: string;
  ends_on: string;
  first_week_monday: string;
  status: string;
}
export interface SchoolClass {
  id: Identifier;
  term_id: Identifier;
  code: string;
  name: string;
  grade: string | null;
  student_count: number;
}
export interface Course {
  id: Identifier;
  code: string;
  name: string;
}
export interface Room {
  id: Identifier;
  code: string;
  name: string;
  kind: 'lab' | 'classroom';
  location: string | null;
}
export interface Period {
  id: Identifier;
  term_id: Identifier;
  period_no: number;
  label: string;
  starts_at: string;
  ends_at: string;
}
export interface Catalogs {
  terms: Term[];
  classes: SchoolClass[];
  courses: Course[];
  rooms: Room[];
  periods: Period[];
}
export interface Student {
  id: Identifier;
  student_no: string;
  name: string;
  class_number: string | null;
}
export interface LayoutItem {
  id?: Identifier;
  item_key?: string;
  itemKey?: string;
  kind: string;
  label: string;
  device_code?: string | null;
  deviceCode?: string;
  x: number;
  y: number;
  width: number;
  height: number;
  rotation: number;
  usable: number;
  locked?: boolean;
  fault_status?: 'normal' | 'fault';
  fault_type?: string | null;
  fault_reason?: string | null;
  device_revision?: number;
}
export interface Layout {
  id: Identifier;
  room_id: Identifier;
  version: number;
  width: number;
  height: number;
  status: string;
}
export interface Assignment {
  layout_item_id: Identifier;
  student_id: Identifier;
  name: string;
  student_no: string;
}
export interface Seating {
  students?: Pick<Student, 'id' | 'student_no' | 'name' | 'class_number'>[];
  layout: Layout | null;
  items: LayoutItem[];
  plan: {
    id: Identifier;
    version: number;
    status: string;
    layout_version_id: Identifier;
  } | null;
  assignments: Assignment[];
}
export interface Lesson {
  individually_adjusted?: number | boolean;
  origin_entry_id?: Identifier | null;
  id: Identifier;
  class_id: Identifier;
  course_id: Identifier;
  teacher_id: Identifier;
  room_id: Identifier | null;
  period_id?: Identifier | null;
  lesson_date: string;
  scheduled_at: string;
  scheduled_ends_at: string;
  status: 'scheduled' | 'in_progress' | 'completed' | 'cancelled';
  venue: string;
  version: number;
  class_name: string;
  course_name: string;
  teacher_name: string;
  room_name: string | null;
  period_label: string | null;
  review_result: string | null;
}
export interface SeatSnapshot {
  seat_label: string;
  device_code: string | null;
  x: number;
  y: number;
  width: number;
  height: number;
}
export interface Participant {
  id: Identifier;
  student_id: Identifier;
  name: string;
  seat: SeatSnapshot | null;
}
export interface DrawResult {
  id: Identifier;
  round_id: Identifier;
  lesson_student_id: Identifier;
  sequence: number;
  status: string;
  name: string;
  seat_label: string | null;
  marked: boolean;
  note: string | null;
  revision: number;
}
export type DrawNoteEventType = 'marked' | 'unmarked' | 'updated' | 'imported' | 'current';
export interface DrawNoteEvent {
  id: Identifier;
  revision: number;
  marked: boolean;
  note: string | null;
  event_type: DrawNoteEventType;
  occurred_at: string;
  actor_name: string;
}
export interface DrawNoteSummary extends DrawNoteEvent {
  lesson_id: Identifier;
  lesson_student_id: Identifier;
  student_id: Identifier;
  class_id: Identifier;
  draw_result_id: Identifier | null;
  class_name: string;
  name: string;
  student_no: string;
  course_name: string;
  lesson_date: string;
  seat_label: string | null;
  current_marked: boolean;
}
export interface DrawNotePage {
  items: DrawNoteSummary[];
  total: number;
  page: number;
  pageSize: number;
}
export interface Answer {
  id: Identifier;
  lesson_student_id: Identifier;
  prompt_snapshot: string;
  response_snapshot: string | null;
  result: string;
  knowledge_point: string | null;
  name: string;
  created_at: string;
}
export interface Behavior {
  id: Identifier;
  lesson_student_id: Identifier | null;
  type: string;
  description: string;
  name: string | null;
  occurred_at: string;
}
export interface LessonDetail {
  reviews: {
    revision: number;
    result: string;
    reason: string | null;
    confirmed_at: string;
    superseded_at: string | null;
    confirmed_by: string;
  }[];
  layoutState: { layout: Pick<Layout, 'id' | 'width' | 'height'> | null; items: LayoutItem[] };
  lesson: Pick<
    Lesson,
    | 'id'
    | 'class_id'
    | 'course_id'
    | 'teacher_id'
    | 'class_name'
    | 'course_name'
    | 'room_name'
    | 'status'
    | 'venue'
    | 'lesson_date'
  > & {
    plan_id: Identifier | null;
    started_at: string | null;
    ended_at: string | null;
  };
  students: Participant[];
  draws: DrawResult[];
  drawRemaining: number;
  answers: Answer[];
  behaviors: Behavior[];
}
export interface Followup {
  id: Identifier;
  name: string;
  class_name: string;
  lesson_date: string;
  status: string;
  content: string;
  version: number;
  due_at: string | null;
  review_note: string | null;
  prompt_snapshot: string | null;
  behavior_description: string | null;
  answer_result: string | null;
}
export interface Account {
  id: Identifier;
  username: string;
  display_name: string;
  role: string;
  status: string;
  can_manage_support: number;
  must_change_password?: number;
  classIds: Identifier[];
  courseIds?: Identifier[];
}
