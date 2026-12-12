package org.asciidoc.intellij.editor;

import com.intellij.codeInsight.hints.InlayHintsSettings;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.impl.SoftWrapModelImpl;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import org.asciidoc.intellij.actions.asciidoc.AsciiDocTableAlignmentHints;
import org.asciidoc.intellij.file.AsciiDocFileType;

public final class AsciiDocInlaySettingsListener implements InlayHintsSettings.SettingsListener {
  @Override
  public void settingsChanged() {
    if (!AsciiDocTableAlignmentHints.supportsUnwrappedTables()) {
      return;
    }
    ApplicationManager.getApplication().invokeLater(() -> {
      for (Editor editor : EditorFactory.getInstance().getAllEditors()) {
        VirtualFile file = FileDocumentManager.getInstance().getFile(editor.getDocument());
        if (!editor.isDisposed() && editor instanceof EditorEx editorEx && file != null
          && file.getFileType() == AsciiDocFileType.INSTANCE) {
          if (editorEx.getSoftWrapModel() instanceof SoftWrapModelImpl model) {
            model.getApplianceManager().reset();
          }
          editorEx.reinitSettings();
        }
      }
    });
  }
}
