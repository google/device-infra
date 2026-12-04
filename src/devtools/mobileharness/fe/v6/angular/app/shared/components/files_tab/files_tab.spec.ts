import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {By} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';

import {Observable, of, throwError} from 'rxjs';

import {FileExplorer} from '../../../core/models/common_models';
import {SnackBarService} from '../../../shared/services/snackbar_service';
import * as safeDom from '../../utils/safe_dom';
import {FilesTab} from './files_tab';

@Component({
  imports: [FilesTab],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-files-tab
      [id]="id"
      [fileExplorer]="fileExplorer"
      [getFileContent]="getFileContent"
      [emptyMessage]="emptyMessage"
      (download)="onDownload($event)"
    />
  `,
})
class TestHostComponent {
  id = 'test_resource_123';
  fileExplorer: FileExplorer = {
    cnsPath: '/cns-fake/test-cns-path',
    files: [
      {
        path: 'folder/file1.txt',
        size: 100,
        viewable: true,
      },
      {
        path: 'folder/subfolder/file2.txt',
        size: 400,
        viewable: true,
      },
      {
        path: 'image.png',
        size: 1024,
        viewable: false,
      },
      {
        path: 'data.bin',
        size: 2048,
        viewable: false,
      },
    ],
  };
  emptyMessage = 'No files found';
  getFileContent = (path: string): Observable<string> =>
    of(`mocked file content for ${path}`);

  lastDownloadedPath = '';

  onDownload(event: {path: string; event: Event}) {
    this.lastDownloadedPath = event.path;
  }
}

/** Hosts the files tab inside a detail sheet container of a given width. */
@Component({
  imports: [FilesTab],
  styles: `
    .sheet {
      container: detail-sheet / inline-size;
    }
  `,
  template: `
    <div class="sheet" [style.width.px]="sheetWidth()">
      <app-files-tab
        id="sheet_resource"
        [fileExplorer]="fileExplorer"
        [getFileContent]="getFileContent"
      />
    </div>
  `,
})
class DetailSheetHost {
  readonly sheetWidth = signal(1200);
  readonly fileExplorer: FileExplorer = {
    files: [{path: 'logs/run.log', size: 100, viewable: true}],
  };
  readonly getFileContent = (path: string): Observable<string> =>
    of(`content of ${path}`);
}

describe('FilesTab Component', () => {
  let fixture: ComponentFixture<TestHostComponent>;
  let component: FilesTab;
  let snackBarSpy: jasmine.SpyObj<SnackBarService>;

  beforeEach(async () => {
    snackBarSpy = jasmine.createSpyObj('SnackBarService', [
      'showSuccess',
      'showError',
    ]);

    await TestBed.configureTestingModule({
      imports: [TestHostComponent],
      providers: [
        provideNoopAnimations(),
        {provide: SnackBarService, useValue: snackBarSpy},
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TestHostComponent);
    fixture.detectChanges();
    component = fixture.debugElement.query(
      By.directive(FilesTab),
    ).componentInstance;
  });

  it('should compile and display cnsPath', () => {
    expect(component).toBeTruthy();
    const cnsText = fixture.debugElement.query(By.css('.cns-path-text'));
    expect(cnsText.nativeElement.textContent.trim()).toBe(
      '/cns-fake/test-cns-path',
    );
  });

  it('should render correct empty state message when there are no files', () => {
    fixture.componentInstance.fileExplorer = {files: []};
    fixture.detectChanges();

    const emptyText = fixture.debugElement.query(By.css('.files-empty-text'));
    expect(emptyText.nativeElement.textContent.trim()).toBe('No files found');
  });

  it('should default to flat view and list files in flat list', () => {
    const fileNodes = fixture.debugElement.queryAll(By.css('.file-node'));
    expect(fileNodes.length).toBe(4);
    const textNode = fileNodes[0].query(By.css('.file-name-text'));
    expect(textNode.nativeElement.textContent.trim()).toContain(
      'folder/file1.txt',
    );
  });

  it('should support searching and filter files dynamically', () => {
    component.searchTerm.set('image');
    fixture.detectChanges();

    const fileNodes = fixture.debugElement.queryAll(By.css('.file-node'));
    expect(fileNodes.length).toBe(1);
    const textNode = fileNodes[0].query(By.css('.file-name-text'));
    expect(textNode.nativeElement.textContent.trim()).toContain('image.png');
  });

  it('should change view mode to tree and build hierarchy', () => {
    component.setViewMode('tree');
    fixture.detectChanges();

    const directories = fixture.debugElement.queryAll(
      By.css('.directory-node'),
    );
    const files = fixture.debugElement.queryAll(By.css('.file-node'));

    // Directory nodes built for hierarchical paths
    expect(directories.length).toBe(2);
    // Tree shows files under expanded folders
    expect(files.length).toBe(4);
  });

  it('should handle preview content loading', async () => {
    const txtFile = fixture.componentInstance.fileExplorer.files?.[0];
    if (!txtFile) {
      fail('Expected fileExplorer.files[0] to be defined');
      return;
    }
    component.selectFile(txtFile);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const previewPre = fixture.debugElement.query(By.css('.preview-text-pre'));
    expect(previewPre).not.toBeNull();
    expect(previewPre.nativeElement.textContent.trim()).toBe(
      'mocked file content for folder/file1.txt',
    );
  });

  it('should reset activeFile via linkedSignal when fileExplorer input changes', () => {
    const txtFile = fixture.componentInstance.fileExplorer.files?.[0]!;
    component.selectFile(txtFile);
    expect(component.activeFile()).toBe(txtFile);

    // Update fileExplorer input
    fixture.componentInstance.fileExplorer = {
      cnsPath: '/cns-fake/new-path',
      files: [{path: 'new_file.log', viewable: true}],
    };
    fixture.detectChanges();

    expect(component.activeFile()).toBeNull();
  });

  it('should format int64 sizes rendered as JSON strings', () => {
    expect(component.formatBytes('0')).toBe('0 Bytes');
    expect(component.formatBytes(0)).toBe('0 Bytes');
    expect(component.formatBytes('2048')).toBe('2 KB');
    expect(component.formatBytes(2 * 1024 ** 4)).toBe('2048 GB');
    expect(component.formatBytes(undefined)).toBe('unknown size');
    expect(component.formatBytes(null as unknown as undefined)).toBe(
      'unknown size',
    );
    expect(component.formatBytes('')).toBe('unknown size');
    expect(component.formatBytes('   ')).toBe('unknown size');
    expect(component.formatBytes(-1)).toBe('unknown size');
    expect(component.formatBytes('not a number')).toBe('unknown size');

    expect(component.getFileMetaString('0')).toBe('0 Bytes');
    expect(component.getFileMetaString(undefined)).toBe('0 Bytes');

    component.selectFile({
      path: 'huge.log',
      size: String(20 * 1024 * 1024),
      viewable: true,
    });
    expect(component.isFileTooLarge()).toBeTrue();
  });

  it('closes the preview with the Files back button', async () => {
    component.selectFile(fixture.componentInstance.fileExplorer.files![0]);
    fixture.detectChanges();
    await fixture.whenStable();

    fixture.debugElement
      .query(By.css('.preview-back-btn'))
      .nativeElement.click();
    fixture.detectChanges();

    expect(component.activeFile()).toBeNull();
    expect(
      fixture.debugElement.query(By.css('.file-preview-panel')),
    ).toBeNull();
  });
});

describe('FilesTab layout in a detail sheet', () => {
  let fixture: ComponentFixture<DetailSheetHost>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DetailSheetHost],
      providers: [
        provideNoopAnimations(),
        {
          provide: SnackBarService,
          useValue: jasmine.createSpyObj('SnackBarService', ['showSuccess']),
        },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(DetailSheetHost);
    document.body.appendChild(fixture.nativeElement);
  });

  afterEach(() => {
    fixture.destroy();
    fixture.nativeElement.remove();
  });

  function element(selector: string): HTMLElement {
    return fixture.debugElement.query(By.css(selector)).nativeElement;
  }

  async function openFileInSheet(width: number) {
    fixture.componentInstance.sheetWidth.set(width);
    fixture.detectChanges();
    element('.file-node').click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('keeps the wide explorer column in a wide sheet', async () => {
    await openFileInSheet(1200);

    const explorer = element('.file-explorer-panel');
    expect(explorer.getBoundingClientRect().width).toBeGreaterThanOrEqual(320);
    expect(getComputedStyle(explorer).visibility).toBe('visible');
    expect(getComputedStyle(element('.preview-back-btn')).display).toBe('none');
  });

  it('narrows the explorer to 236px in a sheet of 960px or less', async () => {
    await openFileInSheet(900);

    const explorer = element('.file-explorer-panel');
    const wrapper = element('.split-view-wrapper');
    const previewOffset =
      element('.file-preview-panel').getBoundingClientRect().left -
      wrapper.getBoundingClientRect().left -
      wrapper.clientLeft;
    expect(getComputedStyle(explorer).width).toBe('236px');
    expect(previewOffset).toBe(236);
    expect(getComputedStyle(explorer).visibility).toBe('visible');
    expect(getComputedStyle(element('.preview-back-btn')).display).toBe('none');
  });

  it('shows the preview full width with a Files button in a sheet of 680px or less', async () => {
    await openFileInSheet(600);

    const wrapper = element('.split-view-wrapper');
    expect(getComputedStyle(element('.file-explorer-panel')).visibility).toBe(
      'hidden',
    );
    expect(element('.file-preview-panel').getBoundingClientRect().width).toBe(
      wrapper.clientWidth,
    );
    expect(getComputedStyle(element('.preview-back-btn')).display).toBe('flex');
  });

  it('shows the full-width file list again after the Files button in a narrow sheet', async () => {
    await openFileInSheet(600);

    element('.preview-back-btn').click();
    fixture.detectChanges();

    const explorer = element('.file-explorer-panel');
    expect(
      fixture.debugElement.query(By.css('.file-preview-panel')),
    ).toBeNull();
    expect(getComputedStyle(explorer).visibility).toBe('visible');
    expect(explorer.getBoundingClientRect().width).toBe(
      element('.split-view-wrapper').clientWidth,
    );
  });
});
