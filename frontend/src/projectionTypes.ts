export interface ProjectionSeat {
  seatLabel: string | null;
  deviceCode: string | null;
  studentName: string | null;
  x: number;
  y: number;
  width: number;
  height: number;
  rotation: number;
}

export interface ProjectionData {
  className: string;
  width: number;
  height: number;
  hasSeating: boolean;
  seats: ProjectionSeat[];
  selected: { name: string; seatLabel: string | null }[];
}

export interface ProjectionStatus {
  active: boolean;
  publishedRoundId: string | null;
}
