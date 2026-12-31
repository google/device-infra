/**
 * @fileoverview Section navigation rail, scrolling pane shell, and single-Save
 * footer shared by the 1P device and host configuration dialogs.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  input,
  model,
  output,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

import {
  formatCount,
  formatCountedNoun,
  formatNames,
} from '../config_format_utils';

/** Metadata and current edit state for one section in the navigation rail. */
export interface ConfigSectionItem {
  readonly id: string;
  readonly label: string;
  readonly icon: string;
  /** Whether Config Pusher locks this section (ignored when readOnly is set). */
  readonly locked?: boolean;
  /** Whether this section has unsaved changes. */
  readonly dirty?: boolean;
  /** Number of validation problems in this section. */
  readonly problemCount?: number;
  /** Optional heading shown in the pane header; defaults to `label`. */
  readonly heading?: string;
}

/** Summary shown in the footer status slot of a multi-section config dialog. */
export interface ConfigSectionStatus {
  readonly kind: 'problem' | 'dirty' | 'unsaved' | 'idle';
  readonly text: string;
  readonly firstProblemSectionId?: string;
}

/** Options controlling {@link formatSectionStatus}. */
export interface SectionStatusOptions {
  readonly readOnly?: boolean;
  readonly startsDirty?: boolean;
}

/** Computes the footer status summary across all editable sections. */
export function formatSectionStatus(
  sections: readonly ConfigSectionItem[],
  options: SectionStatusOptions = {},
): ConfigSectionStatus {
  const editable = options.readOnly
    ? []
    : sections.filter((section) => !section.locked);
  const invalid = editable.filter(
    (section) => (section.problemCount ?? 0) > 0,
  );
  if (invalid.length > 0) {
    const total = invalid.reduce(
      (sum, section) => sum + (section.problemCount ?? 0),
      0,
    );
    const where =
      invalid.length > 2
        ? `${formatCount(invalid.length)} sections`
        : formatNames(invalid.map((section) => section.label));
    return {
      kind: 'problem',
      text: `Fix ${formatCountedNoun(total, 'problem')} in ${where}`,
      firstProblemSectionId: invalid[0].id,
    };
  }

  const changedNames = editable
    .filter((section) => section.dirty)
    .map((section) => section.label);
  if (changedNames.length > 2) {
    return {
      kind: 'dirty',
      text: `Unsaved changes in ${formatCount(changedNames.length)} sections`,
    };
  }
  if (changedNames.length > 0) {
    return {
      kind: 'dirty',
      text: `Unsaved changes in ${formatNames(changedNames)}`,
    };
  }
  if (options.startsDirty && editable.length > 0) {
    return {kind: 'unsaved', text: 'Not saved yet'};
  }
  return {kind: 'idle', text: ''};
}

/**
 * Renders a section rail, a single scrolling pane with a sticky title row
 * (`[headStart]`, `[headEnd]`, `[headFilter]`, and `[note]` slots), a `[dock]`
 * slot for errors above the footer, and a footer with one Save button (or Close
 * when no section is editable).
 */
@Component({
  selector: 'app-config-section-list',
  templateUrl: './section_list.ng.html',
  styleUrl: './section_list.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule, MatProgressSpinnerModule],
  host: {'[class.csl-saving]': 'saving()'},
})
export class ConfigSectionListComponent {
  /** Sections shown in the navigation rail, in display order. */
  readonly sections = input.required<readonly ConfigSectionItem[]>();
  /** ID of the currently open section. */
  readonly activeSectionId = model.required<string>();
  /** Whether the whole dialog is read-only. */
  readonly readOnly = input(false);
  /** Whether Save starts enabled before any edit (for unstored configs). */
  readonly startsDirty = input(false);
  /** Whether a save request is currently in flight. */
  readonly saving = input(false);
  /** Whether to render the footer row. */
  readonly showFooter = input(true);

  /** Emits the active section ID when the user clicks Undo changes. */
  readonly undoSection = output<string>();
  /** Emits the first invalid section ID when the user clicks Fix N problems. */
  readonly fixProblem = output<string>();
  /** Emits when the user clicks Save. */
  readonly save = output<void>();
  /** Emits when the user clicks Cancel or Close. */
  readonly cancel = output<void>();

  private readonly paneEl =
    viewChild.required<ElementRef<HTMLElement>>('pane');
  private readonly paneHeading =
    viewChild<ElementRef<HTMLHeadingElement>>('paneHeading');
  private lastActiveSectionId: string | undefined;

  protected readonly isScrolled = signal(false);

  protected readonly hasEditableSection = computed(
    () =>
      !this.readOnly() && this.sections().some((section) => !section.locked),
  );

  protected readonly activeSection = computed<ConfigSectionItem | undefined>(
    () => {
      const sections = this.sections();
      return (
        sections.find((section) => section.id === this.activeSectionId()) ??
        sections[0]
      );
    },
  );

  protected readonly isActiveEditable = computed(() => {
    const active = this.activeSection();
    return Boolean(active && !this.readOnly() && !active.locked);
  });

  protected readonly status = computed(() =>
    formatSectionStatus(this.sections(), {
      readOnly: this.readOnly(),
      startsDirty: this.startsDirty(),
    }),
  );

  protected readonly isSaveDisabled = computed(() => {
    const kind = this.status().kind;
    return this.saving() || kind === 'problem' || kind === 'idle';
  });

  constructor() {
    effect(() => {
      const active = this.activeSection();
      if (!active) {
        this.lastActiveSectionId = undefined;
        return;
      }
      if (this.activeSectionId() !== active.id) {
        this.activeSectionId.set(active.id);
      }
      if (active.id !== this.lastActiveSectionId) {
        this.lastActiveSectionId = active.id;
        untracked(() => {
          this.scrollToTop();
        });
      }
    });
  }

  /** Opens `sectionId` and resets pane scroll only when switching sections. */
  selectSection(sectionId: string): void {
    const previousId = this.activeSection()?.id;
    this.activeSectionId.set(sectionId);
    const nextId = this.activeSection()?.id;
    if (nextId !== previousId) {
      // Record synchronously so the effect keeps scroll set by callers.
      this.lastActiveSectionId = nextId;
      this.scrollToTop();
    }
  }

  /** Scrolls the active pane back to the top and clears its scroll divider. */
  scrollToTop(): void {
    this.paneEl().nativeElement.scrollTop = 0;
    this.isScrolled.set(false);
  }

  /** Moves focus to the active section heading without scrolling. */
  focusHeading(): void {
    this.paneHeading()?.nativeElement.focus({preventScroll: true});
  }

  protected railAriaLabel(section: ConfigSectionItem): string | null {
    if (this.readOnly()) return null;
    if (section.locked) {
      return `${section.label}, managed by Config Pusher`;
    }
    const states: string[] = [];
    const problemCount = section.problemCount ?? 0;
    if (problemCount > 0) {
      states.push(formatCountedNoun(problemCount, 'problem'));
    }
    if (section.dirty) {
      states.push('unsaved changes');
    }
    return states.length > 0 ? `${section.label}, ${states.join(', ')}` : null;
  }

  protected onPaneScroll(): void {
    this.isScrolled.set(this.paneEl().nativeElement.scrollTop > 0);
  }

  protected onUndo(sectionId: string): void {
    this.undoSection.emit(sectionId);
    this.focusHeading();
  }

  protected onFixProblem(): void {
    const targetId = this.status().firstProblemSectionId;
    if (!targetId) return;
    this.selectSection(targetId);
    this.fixProblem.emit(targetId);
  }
}
