export function defaultQuestionImportSubject(subjects: readonly { id: string }[]) {
  const courseId = subjects[0]?.id ?? '';
  return { courseId, shared: !!courseId };
}

interface ChapterCourses {
  single_course_id: string | null;
  course_count: number;
}

export function questionImportTarget(
  subjects: readonly { id: string }[],
  courseScope: string,
  chapter?: ChapterCourses,
) {
  const knownCourse = (id: string) => subjects.some((subject) => subject.id === id);
  if (courseScope === 'unassigned') return { courseId: '', shared: false, needsCourse: false };
  if (knownCourse(courseScope)) return { courseId: courseScope, shared: true, needsCourse: false };
  if (chapter?.course_count === 1 && chapter.single_course_id === null)
    return { courseId: '', shared: false, needsCourse: false };
  if (
    chapter?.course_count === 1 &&
    chapter.single_course_id &&
    knownCourse(chapter.single_course_id)
  )
    return { courseId: chapter.single_course_id, shared: true, needsCourse: false };
  if (chapter && chapter.course_count > 1 && subjects.length)
    return { courseId: '', shared: true, needsCourse: true };
  return { ...defaultQuestionImportSubject(subjects), needsCourse: false };
}

export function chapterAfterQuestionImport(
  currentChapter: string | null,
  chapters: readonly string[],
) {
  if (currentChapter !== null && chapters.includes(currentChapter)) return currentChapter;
  return chapters.length === 1 ? chapters[0] : null;
}
