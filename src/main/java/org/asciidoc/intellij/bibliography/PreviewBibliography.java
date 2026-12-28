package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import org.asciidoc.intellij.asciidoc.AntoraReferenceAdapter;
import org.asciidoc.intellij.psi.AsciiDocUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Access to the bibliography of the page that is currently rendered in the preview. The Antora module and the file of
 * the page come from the {@link AntoraReferenceAdapter}, which the preview sets while the page is rendered, as the
 * extensions are shared.
 * <p>
 * The values of the attributes come from the document, so Asciidoctor applies its rules: an attribute entry applies
 * from its position on, and references to attributes are expanded. Only a value that the <code>antora.yml</code> sets
 * hard is taken from the <code>antora.yml</code> as it is written, because the preview expands references in the
 * attributes of the <code>antora.yml</code>, which Antora doesn't do for these attributes.
 */
public final class PreviewBibliography {

  private PreviewBibliography() {
  }

  /**
   * The renderer for the bibliography of the current page.
   *
   * @param database the value of <code>bibliography-database</code> in the document, or null
   * @return null if there is no bibliography configured, or if it is not readable
   */
  static @Nullable BibliographyRenderer renderer(@Nullable Object database) {
    Project project = AntoraReferenceAdapter.getProject();
    if (project == null) {
      return null;
    }
    VirtualFile moduleDir = AntoraReferenceAdapter.getAntoraModuleDir();
    File pageDir = AntoraReferenceAdapter.getFileBaseDir();
    VirtualFile file = ReadAction.computeBlocking(() -> {
      String value = AsciiDocBibliography.hardAntoraValue(project, moduleDir, AsciiDocBibliography.DATABASE_ATTRIBUTE);
      return AsciiDocBibliography.resolveFile(moduleDir, pageDir == null ? null : LocalFileSystem.getInstance().findFileByIoFile(pageDir),
        value != null ? value : database == null ? null : database.toString());
    });
    return file == null ? null : BibliographyRenderer.forFile(file);
  }

  /**
   * The value of the attribute <code>bibliography-page</code> of the current page, which is a resource ID or a path.
   *
   * @param page the value of <code>bibliography-page</code> in the document, or null
   * @return null if there is none
   */
  static @Nullable String page(@Nullable Object page) {
    Project project = AntoraReferenceAdapter.getProject();
    if (project == null) {
      return null;
    }
    VirtualFile moduleDir = AntoraReferenceAdapter.getAntoraModuleDir();
    String hard = ReadAction.computeBlocking(
      () -> AsciiDocBibliography.hardAntoraValue(project, moduleDir, AsciiDocBibliography.PAGE_ATTRIBUTE));
    if (hard != null) {
      return hard;
    }
    if (page == null) {
      return null;
    }
    String value = page.toString().trim().replaceFirst("@$", "").trim();
    return value.isEmpty() ? null : value;
  }

  /**
   * Whether the value of the attribute <code>bibliography-page</code> is the page that is currently rendered.
   * The value is an absolute path, a path relative to the page, or a resource ID.
   */
  static boolean isCurrentPage(@NotNull String page) {
    Project project = AntoraReferenceAdapter.getProject();
    File dir = AntoraReferenceAdapter.getFileBaseDir();
    String name = AntoraReferenceAdapter.getFileName();
    if (project == null || dir == null || name == null) {
      return false;
    }
    String current = FileUtil.toCanonicalPath(new File(dir, name).getAbsolutePath());
    String value = FileUtil.toSystemIndependentName(page);
    if (AsciiDocBibliography.isAbsolute(value)) {
      return FileUtil.pathsEqual(current, FileUtil.toCanonicalPath(value));
    }
    List<String> candidates = new ArrayList<>();
    candidates.add(FileUtil.toCanonicalPath(new File(dir, value).getAbsolutePath()));
    VirtualFile moduleDir = AntoraReferenceAdapter.getAntoraModuleDir();
    if (moduleDir != null) {
      // a resource ID without a family is a page in the pages directory of the module
      candidates.add(FileUtil.toCanonicalPath(new File(moduleDir.getPath(), "pages/" + value).getAbsolutePath()));
      VirtualFile sourceDir = LocalFileSystem.getInstance().findFileByIoFile(dir);
      List<String> replaced = ReadAction.computeBlocking(
        () -> AsciiDocUtil.replaceAntoraPrefix(project, moduleDir, sourceDir, value, "page"));
      for (String path : replaced) {
        candidates.add(FileUtil.toCanonicalPath(path));
      }
    }
    return candidates.stream().anyMatch(candidate -> FileUtil.pathsEqual(current, candidate));
  }

  static @NotNull String escape(@NotNull String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }
}
