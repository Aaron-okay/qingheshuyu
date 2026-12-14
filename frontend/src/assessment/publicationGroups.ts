import type { Publication } from './managementTypes';

export interface PublicationGroup {
  key: string;
  paper: Publication;
  classes: Publication[];
}

export interface PublicationFilters {
  classId: string;
  grade: string;
  chapter: string;
}

export function groupPublications(publications: Publication[]): PublicationGroup[] {
  const groups = new Map<string, PublicationGroup>();
  for (const publication of publications) {
    // A new issuance remains separate even if it reuses a title or a question snapshot.
    const key = publication.publication_batch_id
      ? `batch:${publication.publication_batch_id}`
      : `publication:${publication.id}`;
    const group = groups.get(key);
    if (group) group.classes.push(publication);
    else groups.set(key, { key, paper: publication, classes: [publication] });
  }
  return [...groups.values()];
}

export function matchesPublication(group: PublicationGroup, filters: PublicationFilters): boolean {
  const chapter = filters.chapter.trim().toLocaleLowerCase();
  return group.classes.some(
    (publication) =>
      (!filters.classId || publication.class_id === filters.classId) &&
      (!filters.grade || publication.class_grade === filters.grade) &&
      (!chapter ||
        [...(publication.chapters ?? []), ...(publication.knowledge_points ?? [])].some((label) =>
          label.toLocaleLowerCase().includes(chapter),
        )),
  );
}
