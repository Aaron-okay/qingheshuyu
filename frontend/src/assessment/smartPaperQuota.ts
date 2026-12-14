export type SmartPaperRule = {
  chapter: string;
  type: 'single' | 'judgment' | 'ordering';
  count: number;
  points: number;
  difficulty?: number;
};

export type SmartPaperQuota = { count: number; points: number; rules: SmartPaperRule[] };
