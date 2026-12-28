package org.asciidoc.intellij.bibliography;

import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.impl.FakePsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Target of a reference to an entry in a bibliography file. The file doesn't need to have a PSI,
 * as the file type of a BibTeX file depends on the plugins installed.
 */
public class AsciiDocBibliographyEntryElement extends FakePsiElement {
  private final Project project;
  private final VirtualFile file;
  private final BibTexEntry entry;

  public AsciiDocBibliographyEntryElement(@NotNull Project project, @NotNull VirtualFile file, @NotNull BibTexEntry entry) {
    this.project = project;
    this.file = file;
    this.entry = entry;
  }

  public @NotNull VirtualFile getVirtualFile() {
    return file;
  }

  public @NotNull String getEntryId() {
    return entry.id();
  }

  @Override
  public int getTextOffset() {
    return entry.offset();
  }

  @Override
  public String getName() {
    return entry.id();
  }

  @Override
  public @NotNull Project getProject() {
    return project;
  }

  @Override
  public PsiElement getParent() {
    return getContainingFile();
  }

  @Override
  public @Nullable PsiFile getContainingFile() {
    return PsiManager.getInstance(project).findFile(file);
  }

  @Override
  public boolean isValid() {
    return file.isValid() && !project.isDisposed();
  }

  @Override
  public void navigate(boolean requestFocus) {
    new OpenFileDescriptor(project, file, entry.offset()).navigate(requestFocus);
  }

  @Override
  public boolean canNavigate() {
    return isValid();
  }

  @Override
  public boolean canNavigateToSource() {
    return isValid();
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof AsciiDocBibliographyEntryElement other)) {
      return false;
    }
    return file.equals(other.file) && entry.equals(other.entry);
  }

  @Override
  public int hashCode() {
    return 31 * file.hashCode() + entry.hashCode();
  }
}
