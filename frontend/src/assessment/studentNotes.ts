export interface QuestionNote {
  id: string;
  question_key: string;
  content: string;
  revision: number;
}

export interface StudentNoteItem {
  id: string;
  attempt_id: string;
  question_key: string;
  chapter: string;
  prompt: string;
  content: string;
  updated_at: string;
  source_title: string;
}
