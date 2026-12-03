/*
 * Copyright 2013 Julien Viet
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.asciidoc.intellij.editor;

import com.intellij.codeHighlighting.BackgroundEditorHighlighter;
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.trustedProjects.TrustedProjectsListener;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.EditorColorsListener;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorLocation;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.fileEditor.FileEditorStateLevel;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.util.Alarm;
import com.intellij.util.FileContentUtilCore;
import com.intellij.util.messages.MessageBusConnection;
import org.asciidoc.intellij.AsciiDocExtensionService;
import org.asciidoc.intellij.AsciiDocWrapper;
import org.asciidoc.intellij.antora.AntoraSiteManifestService;
import org.asciidoc.intellij.download.AsciiDocDownloadNotificationProvider;
import org.asciidoc.intellij.psi.AsciiDocUtil;
import org.asciidoc.intellij.editor.jcef.AsciiDocJCEFHtmlPanel;
import org.asciidoc.intellij.editor.jcef.AsciiDocJcefRecovery;
import org.asciidoc.intellij.editor.jeditor.JeditorHtmlPanelProvider;
import org.asciidoc.intellij.settings.AsciiDocApplicationSettings;
import org.asciidoc.intellij.settings.AsciiDocPreviewSettings;
import org.asciidoc.intellij.threading.AsciiDocProcessUtil;
import org.intellij.lang.annotations.Language;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * @author Julien Viet
 */
public class AsciiDocPreviewEditor extends UserDataHolderBase implements FileEditor {

  private static final Logger LOG = Logger.getInstance(AsciiDocPreviewEditor.class);
  private final AsciiDocExtensionService extensionService = ApplicationManager.getApplication().getService(AsciiDocExtensionService.class);
  /**
   * single threaded with one task queue (one for each editor window).
   */
  private final LazyApplicationPoolExecutor lazyExecutor = new LazyApplicationPoolExecutor(this);
  private final JLabel hint;

  /**
   * Indicates whether the HTML preview is obsolete and should regenerated from the AsciiDoc {@link #document}.
   */
  private transient String currentContent = null;
  private transient int lastRenderCycle = 0;
  private final AtomicInteger forcedRenderCycle = new AtomicInteger(1);
  private final ConcurrentLinkedQueue<VFileEvent> pendingVfsEvents = new ConcurrentLinkedQueue<>();
  private final AtomicBoolean vfsCheckScheduled = new AtomicBoolean(false);

  private transient int targetLineNo = 0;

  /**
   * The {@link Document} previewed in this editor.
   */
  private final Document document;
  private final Project project;
  private Editor editor;

  /**
   * The directory which holds the temporary images.
   */
  private final Path tempImagesPath;

  @NotNull
  private final JPanel myHtmlPanelWrapper;

  private volatile AsciiDocHtmlPanel myPanel;

  @NotNull
  private final Alarm mySwingAlarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD, this);

  private AsciiDocWrapper asciidoc;

  private static final long SLOW_RENDER_MILLIS = 1000;

  private void render() {
    lazyExecutor.execute(() -> {
      try {
        if (project.isDisposed()) {
          // due to lazy execution, this project have been already closed, do nothing then to avoid exceptions
          return;
        }
        final @Language("asciidoc") String content = document.getText();
        final String config = AsciiDocWrapper.config(document, project);
        List<String> extensions = extensionService.getExtensions(project);
        int currentRenderCycle = forcedRenderCycle.get();
        if (!(config + content).equals(currentContent) || currentRenderCycle != lastRenderCycle) {
          AsciiDocWrapper instance = getAsciiDocInstance();
          VirtualFile file = FileDocumentManager.getInstance().getFile(document);
          if (file != null) {
            String name = file.getName();
            File fileBaseDir = new File("");
            VirtualFile parent = file.getParent();
            if (parent != null && parent.getCanonicalPath() != null) {
              // parent will be null if we use Language Injection and Fragment Editor
              fileBaseDir = new File(parent.getCanonicalPath());
            }
            instance.updateFileName(fileBaseDir, name);
          }
          long renderStart = System.nanoTime();
          String markup = instance.render(content, config, extensions);
          long renderMillis = (System.nanoTime() - renderStart) / 1_000_000;
          if (renderMillis > SLOW_RENDER_MILLIS) {
            LOG.warn("rendering " + (file != null ? file.getName() : "document") + " took " + renderMillis + " ms");
          }
          if (Objects.equals("true", instance.getAttributes().get("asciidoctor-diagram-missing-diagram-extension"))) {
            if (getComponent().isVisible() && getComponent().isDisplayable()) {
              AsciiDocDownloadNotificationProvider.showNotification();
            }
          }
          if (markup != null) {
            AsciiDocHtmlPanel localPanel = myPanel;
            if (localPanel != null) {
              long setHtmlStart = System.nanoTime();
              localPanel.setHtml(markup, instance.getAttributes());
              long setHtmlMillis = (System.nanoTime() - setHtmlStart) / 1_000_000;
              if (setHtmlMillis > SLOW_RENDER_MILLIS) {
                LOG.warn("updating the preview panel took " + setHtmlMillis + " ms");
              }
              synchronized (this) {
                if (myPanel == localPanel) {
                  // only set the content if the panel hasn't been updated (due to settings changed)
                  currentContent = config + content;
                  lastRenderCycle = currentRenderCycle;
                }
              }
            }
          }
        }
        // also called when only the line count changed, so the preview uses it when picking the source line on a click;
        // the panel ignores calls with an unchanged line and line count
        synchronized (this) {
          if (myPanel != null) {
            myPanel.scrollToLine(targetLineNo, document.getLineCount());
          }
        }
      } catch (ProcessCanceledException e) {
        renderIfVisible();
      } catch (Exception ex) {
        String message = "Error rendering preview: " + ex.getMessage();
        LOG.error(message, ex);
        Notification notification = AsciiDocWrapper.getNotificationGroup()
          .createNotification("Error rendering asciidoctor", message,
            NotificationType.ERROR);
        // increase event log counter
        notification.setImportant(true);
        Notifications.Bus.notify(notification);
      }
    });
  }

  private AsciiDocWrapper getAsciiDocInstance() {
    if (asciidoc == null) {
      VirtualFile file = FileDocumentManager.getInstance().getFile(document);
      String name = "unknown";
      VirtualFile parent = null;
      if (file != null) {
        name = file.getName();
        parent = file.getParent();
      }
      asciidoc = new AsciiDocWrapper(project, parent, tempImagesPath, name);
    }
    return asciidoc;
  }

  void renderIfVisible() {
    // visible = preview is enabled
    // displayable = editor window is visible as it is the active editor in a group
    if (myPanel == null && getComponent().isVisible() && getComponent().isDisplayable()) {
      setupPanel();
    }
    if (myPanel != null && getComponent().isVisible() && getComponent().isDisplayable()) {
      render();
    }
  }

  private AsciiDocHtmlPanelProvider retrievePanelProvider(@NotNull AsciiDocApplicationSettings settings) {
    final AsciiDocHtmlPanelProvider.ProviderInfo providerInfo = settings.getAsciiDocPreviewSettings().getHtmlPanelProviderInfo();

    AsciiDocHtmlPanelProvider provider = AsciiDocHtmlPanelProvider.createFromInfo(providerInfo);

    if (provider.isAvailable() != AsciiDocHtmlPanelProvider.AvailabilityInfo.AVAILABLE) {
      settings.setAsciiDocPreviewSettings(new AsciiDocPreviewSettings(settings.getAsciiDocPreviewSettings().getSplitEditorLayout(),
        AsciiDocPreviewSettings.DEFAULT.getHtmlPanelProviderInfo(), settings.getAsciiDocPreviewSettings().getPreviewTheme(),
        settings.getSafe(project), settings.getAsciiDocPreviewSettings().getAttributes(), settings.getAsciiDocPreviewSettings().isVerticalSplit(),
        settings.getAsciiDocPreviewSettings().isEditorFirst(), settings.getAsciiDocPreviewSettings().isEnabledInjections(),
        settings.getAsciiDocPreviewSettings().getLanguageForPassthrough(),
        settings.getAsciiDocPreviewSettings().getDisabledInjectionsByLanguage(),
        settings.getAsciiDocPreviewSettings().isShowAsciiDocWarningsAndErrorsInEditor(),
        settings.getAsciiDocPreviewSettings().isInplacePreviewRefresh(),
        settings.getAsciiDocPreviewSettings().isKrokiEnabled(),
        settings.getAsciiDocPreviewSettings().getKrokiUrl(),
        settings.getAsciiDocPreviewSettings().isAttributeFoldingEnabled(),
        settings.getAsciiDocPreviewSettings().isConversionOfClipboardTextEnabled(),
        settings.getAsciiDocPreviewSettings().isEnableBuiltInMermaid(),
        settings.getAsciiDocPreviewSettings().getZoom(),
        settings.getAsciiDocPreviewSettings().isHideErrorsInSourceBlocks(),
        settings.getAsciiDocPreviewSettings().getHideErrorsByLanguage(),
        settings.getAsciiDocPreviewSettings().getScriptLanguageSettings()));

      /* the following will not work, IntelliJ will show the error "parent must be showing" when this is
         triggered during startup. */
      /*
      Messages.showMessageDialog(
          myHtmlPanelWrapper,
          "Tried to use preview panel provider (" + providerInfo.getName() + "), but it is unavailable. Reverting to default.",
          CommonBundle.getErrorTitle(),
          Messages.getErrorIcon()
      );
      */

      provider = AsciiDocHtmlPanelProvider.getProviders()[0];
    }

    return provider;
  }

  public void printToPdf(String canonicalPath, Consumer<Boolean> success) {
    if (myPanel != null) {
      myPanel.printToPdf(canonicalPath, success);
    }
  }

  public boolean isPrintingSupported() {
    return myPanel != null && myPanel.isPrintingSupported();
  }

  /**
   * Force re-rendering of the preview independent of content changes.
   * Using an integer that increments replace the previous logic where a currently rendering preview
   * reset the flag to re-render the preview.
   */
  private void forceRenderCycle() {
    forcedRenderCycle.incrementAndGet();
  }

  public AsciiDocPreviewEditor(final Document document, Project project) {

    this.document = document;
    this.project = project;

    VirtualFile file = FileDocumentManager.getInstance().getFile(document);
    Path parent = null;
    if (file != null && file.getParent() != null) {
      parent = Path.of(file.getParent().getPath());
    }
    this.tempImagesPath = AsciiDocWrapper.tempImagesPath(parent, project);

    myHtmlPanelWrapper = new JPanel();
    LayoutManager overlay = new OverlayLayout(myHtmlPanelWrapper);
    myHtmlPanelWrapper.setLayout(overlay);
    hint = new JLabel();
    myHtmlPanelWrapper.add(hint);

    myHtmlPanelWrapper.addComponentListener(new ComponentAdapter() {
      @Override
      public void componentShown(ComponentEvent e) {
        renderIfVisible();
      }

      @Override
      public void componentHidden(ComponentEvent e) {
        if (!mySwingAlarm.isDisposed()) {
          mySwingAlarm.addRequest(() -> {
            try {
              if (!mySwingAlarm.isDisposed()) {
                synchronized (this) {
                  if (myPanel != null) {
                    myPanel = detachOldPanelAndCreateAndAttachNewOne(document, tempImagesPath, myHtmlPanelWrapper, hint, myPanel, null, AsciiDocPreviewEditor.this::forceRefresh);
                  }
                }
              }
            } catch (Exception ex) {
              LOG.error("unhandled exception when preparing the preview", ex);
            }
          }, 0, ModalityState.stateForComponent(getComponent()));
        }
      }
    });

    // Set if to false by default, so that it will be enabled only when needed later.
    myHtmlPanelWrapper.setVisible(false);

    MessageBusConnection settingsConnection = ApplicationManager.getApplication().getMessageBus().connect(this);

    settingsConnection.subscribe(AsciiDocApplicationSettings.SettingsChangedListener.TOPIC, new MyUpdatePanelOnSettingsChangedListener());
    settingsConnection.subscribe(EditorColorsManager.TOPIC, new MyEditorColorsListener());
    settingsConnection.subscribe(TrustedProjectsListener.TOPIC, new MyTrustChangedListener());

    // Listen to the document modifications.
    this.document.addDocumentListener(new DocumentListener() {
      @Override
      public void documentChanged(@NotNull DocumentEvent e) {
        renderIfVisible();
      }
    }, this);

    // Listen to any file modification in the project.
    MessageBusConnection connection = project.getMessageBus().connect(this);
    connection.subscribe(DumbService.DUMB_MODE, new DumbService.DumbModeListener() {
      @Override
      public void exitDumbMode() {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
          forceRenderCycle();
          renderIfVisible();
        });
      }
    });
    // a completed download of an Antora site manifest changes how xrefs are resolved
    connection.subscribe(AntoraSiteManifestService.MANIFESTS_CHANGED, () ->
      ApplicationManager.getApplication().executeOnPooledThread(() -> {
        forceRenderCycle();
        renderIfVisible();
      }));
    connection.subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
      @Override
      public void after(@NotNull List<? extends VFileEvent> events) {
        // this listener might be called on a thread that is not allowed to use the read lock, therefore check the events in the background
        boolean queued = false;
        for (VFileEvent event : events) {
          if (AsciiDocUtil.getFileOfEvent(event) != null) {
            pendingVfsEvents.add(event);
            queued = true;
          }
        }
        // one background task handles all events that arrive while it is waiting to run
        if (queued && vfsCheckScheduled.compareAndSet(false, true)) {
          ApplicationManager.getApplication().executeOnPooledThread(() -> {
            vfsCheckScheduled.set(false);
            List<VFileEvent> eventsToCheck = new ArrayList<>();
            VFileEvent pending;
            while ((pending = pendingVfsEvents.poll()) != null) {
              eventsToCheck.add(pending);
            }
            if (project.isDisposed() || eventsToCheck.isEmpty() || !isModifiedInProject(eventsToCheck)) {
              return;
            }
            // As an include might have been modified, force the refresh of the preview
            forceRenderCycle();
            renderIfVisible();
          });
        }
      }

      private boolean isModifiedInProject(List<? extends VFileEvent> events) {
        // any modification of a file within the project refreshes the preview
        return ReadAction.compute(() -> {
          for (VFileEvent event : events) {
            VirtualFile file = AsciiDocUtil.getFileOfEvent(event);
            if (file == null || project.isDisposed()) {
              continue;
            }
            // if the file has been deleted, use the parent folder to determine the module
            if (!file.isValid()) {
              file = file.getParent();
            }
            if (file == null || !file.isValid()) {
              continue;
            }
            // check if the modified file was part of the project
            if (ProjectFileIndex.getInstance(project).getModuleForFile(file) != null) {
              return true;
            }
          }
          return false;
        });
      }
    });

    // some references (for example Antora references) might not have been resolved in dumb mode
    // therefore re-render the preview when the project is no longer in dumb mode.
    class RenderPreviewOnDumbModeChangeListener implements DumbService.DumbModeListener {
      @Override
      public void enteredDumbMode() {
        renderIfVisible();
      }

      @Override
      public void exitDumbMode() {
        renderIfVisible();
      }
    }

    connection.subscribe(DumbService.DUMB_MODE, new RenderPreviewOnDumbModeChangeListener());

  }

  private void setupPanel() {
    if (!mySwingAlarm.isDisposed()) {
      mySwingAlarm.addRequest(() -> {
        try {
          if (!mySwingAlarm.isDisposed()) {
            synchronized (this) {
              if (myPanel == null) {
                final AsciiDocApplicationSettings settings = AsciiDocApplicationSettings.getInstance();
                myPanel = detachOldPanelAndCreateAndAttachNewOne(document, tempImagesPath, myHtmlPanelWrapper, hint, null, retrievePanelProvider(settings), AsciiDocPreviewEditor.this::forceRefresh);
                myPanel.setEditor(editor);
                forceRenderCycle();
                // when this happens, the panel has just been initialized, and it isn't yet displayable; therefore always render it.
                render();
              }
            }
          }
        } catch (Exception ex) {
          LOG.error("unhandled exception when preparing the preview", ex);
        }
      }, 0, ModalityState.stateForComponent(getComponent()));
    }
  }

  /**
   * The JCEF process might have terminated (for example after a suspend), resulting in an NPE within the JCEF classes,
   * or in an IllegalStateException when the IDE has already disposed the terminated CefApp.
   */
  private static AsciiDocHtmlPanel restartJcefAndCreatePanel(AsciiDocHtmlPanelProvider provider, Document document, Path imagesDir,
                                                             Runnable forceRefresh, RuntimeException ex) {
    if (!AsciiDocJcefRecovery.isJcefServerFailure(ex)) {
      throw ex;
    }
    LOG.warn("JCEF panel couldn't be initialized as the JCEF process is not available, trying to restart JCEF", ex);
    if (!AsciiDocJcefRecovery.restartJcef()) {
      throw ex;
    }
    return provider.createHtmlPanel(document, imagesDir, forceRefresh);
  }

  @Contract("_, _, _, null, null -> fail")
  private static AsciiDocHtmlPanel detachOldPanelAndCreateAndAttachNewOne(Document document, Path imagesDir, @NotNull JPanel panelWrapper,
                                                                          @NotNull JLabel hint,
                                                                          @Nullable AsciiDocHtmlPanel oldPanel,
                                                                          @Nullable AsciiDocHtmlPanelProvider newPanelProvider,
                                                                          Runnable forceRefresh) {
    ApplicationManager.getApplication().assertIsDispatchThread();
    if (oldPanel == null && newPanelProvider == null) {
      throw new IllegalArgumentException("Either create new one or leave the old");
    }
    if (oldPanel != null) {
      panelWrapper.remove(oldPanel.getComponent());
      Disposer.dispose(oldPanel);
    }
    if (newPanelProvider == null) {
      return null;
    }

    AsciiDocHtmlPanel newPanel;
    try {
      newPanel = newPanelProvider.createHtmlPanel(document, imagesDir, forceRefresh);
    } catch (IllegalStateException ex) {
      if (ex.getMessage() != null && ex.getMessage().startsWith("JCEF is not supported")) {
        LOG.warn("JCEF panel couldn't be initialized", ex);
        Notification notification = AsciiDocWrapper.getNotificationGroup()
          .createNotification("Error creating JCEF preview", ex.getMessage(), NotificationType.ERROR);
        // increase event log counter
        notification.setImportant(true);
        Notifications.Bus.notify(notification);
        newPanel = new JeditorHtmlPanelProvider().createHtmlPanel(document, imagesDir, forceRefresh);
      } else if (AsciiDocJcefRecovery.isJcefServerFailure(ex)) {
        newPanel = restartJcefAndCreatePanel(newPanelProvider, document, imagesDir, forceRefresh, ex);
      } else {
        throw ex;
      }
    } catch (NullPointerException ex) {
      newPanel = restartJcefAndCreatePanel(newPanelProvider, document, imagesDir, forceRefresh, ex);
    }
    if (oldPanel != null) {
      newPanel.setEditor(oldPanel.getEditor());
    }
    panelWrapper.add(newPanel.getComponent(), BorderLayout.CENTER, 0);

    if (newPanel instanceof AsciiDocJCEFHtmlPanel) {
      hint.setText("<html>If you can read this and not the content of your document, the embedded browser didn't paint the preview.<p>" +
        "Switch to another editor tab and back, or toggle between the split and the preview-only layout, to show the preview again.<p>" +
        "If this happens regularly, open the registry (menu 'Help | Find Action...', then the action 'Registry...'), " +
        "set the key 'ide.browser.jcef.asciidocView.osr.enabled' to 'false', and restart the IDE.<p>" +
        "On a remote desktop, set the key 'ide.browser.jcef.gpu.disable' to 'true' instead, and restart the IDE.");
    } else {
      hint.setText("<html></html>");
    }

    return newPanel;
  }

  private void forceRefresh() {
    forceRenderCycle();
    render();
  }

  /**
   * Get the {@link java.awt.Component} to display as this editor's UI.
   */
  @Override
  @NotNull
  public JComponent getComponent() {
    return myHtmlPanelWrapper;
  }

  /**
   * Get the component to be focused when the editor is opened.
   */
  @Override
  @Nullable
  public JComponent getPreferredFocusedComponent() {
    JComponent preferredFocusedComponent = null;
    if (myPanel != null) {
      preferredFocusedComponent = myPanel.getPreferredFocusedComponent();
    }
    if (preferredFocusedComponent == null) {
      preferredFocusedComponent = myHtmlPanelWrapper;
    }
    return preferredFocusedComponent;
  }

  public AsciiDocHtmlPanel getPanel() {
    return myPanel;
  }

  /**
   * Get the editor displayable name.
   *
   * @return <code>AsciiDoc</code>
   */
  @Override
  @NotNull
  @NonNls
  public String getName() {
    return "Preview";
  }

  /**
   * Get the state of the editor.
   * <p/>
   * Just returns {@link FileEditorState#INSTANCE} as {@link AsciiDocPreviewEditor} is stateless.
   *
   * @param level the level.
   * @return {@link FileEditorState#INSTANCE}
   * @see #setState(com.intellij.openapi.fileEditor.FileEditorState)
   */
  @Override
  @NotNull
  public FileEditorState getState(@NotNull FileEditorStateLevel level) {
    return FileEditorState.INSTANCE;
  }

  /**
   * Set the state of the editor.
   * <p/>
   * Does not do anything as {@link AsciiDocPreviewEditor} is stateless.
   *
   * @param state the new state.
   * @see #getState(com.intellij.openapi.fileEditor.FileEditorStateLevel)
   */
  @Override
  public void setState(@NotNull FileEditorState state) {
  }

  /**
   * Indicates whether the document content is modified compared to its file.
   *
   * @return {@code false} as {@link AsciiDocPreviewEditor} is read-only.
   */
  @Override
  public boolean isModified() {
    return false;
  }

  @Override
  public boolean isValid() {
    return true;
  }

  /**
   * Invoked when the editor is selected.
   * <p/>
   * Refresh view on select (as dependent elements might have changed).
   */
  @Override
  public void selectNotify() {
    renderIfVisible();
    if (FileDocumentManager.getInstance().getUnsavedDocuments().length > 0) {
      ApplicationManager.getApplication().invokeLater(() -> {
        // don't try to run save-all in parallel, therefore synchronize
        if (!project.isDisposed()) {
          // save the content in all other editors as their content might be referenced in preview
          // don't use ApplicationManager.getApplication().saveAll() as it will save in the background and will save settings as well
          // must not be called inside a write action as it might trigger AWT popups in save actions
          try {
            for (Document unsavedDocument : FileDocumentManager.getInstance().getUnsavedDocuments()) {
              FileDocumentManager.getInstance().saveDocument(unsavedDocument);
            }
          } catch (RuntimeException ex) {
            LOG.warn("Unable to save other file (might be a problem in another plugin", ex);
          }
        }
        ApplicationManager.getApplication().runWriteAction(() -> {
          // project might be already closed (yes, this really happens when you work in multiple projects opened in separate windows)
          if (!project.isDisposed()) {
            reprocessAnnotations();
            forceRenderCycle(); // force a refresh of the preview by resetting the current memorized content
            renderIfVisible();
          }
        });
      });
    } else {
      if (!project.isDisposed()) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
          // try to reprocess annotations, but give priority to the write-thread in the EDT
          try {
            AsciiDocProcessUtil.runInReadActionWithWriteActionPriority(this::reprocessAnnotations);
          } catch (ProcessCanceledException ex) {
            LOG.info("Skipping reprocessing annotations due to PCE");
          }
          // force a refresh of the preview by resetting the current memorized content
          forceRenderCycle();
          renderIfVisible();
        });
      }
    }
  }

  private void reprocessAnnotations() {
    PsiDocumentManager pm = PsiDocumentManager.getInstance(project);
    if (pm != null) {
      PsiFile psiFile = pm.getPsiFile(document);
      if (psiFile != null && psiFile.isValid()) {
        DaemonCodeAnalyzer.getInstance(project).restart(psiFile, "AsciiDoc preview updated");
      }
    }
  }

  /**
   * Invoked when the editor is deselected (it does not mean that it is not visible).
   * <p/>
   * Does nothing.
   */
  @Override
  public void deselectNotify() {
  }

  /**
   * Add specified listener.
   * <p/>
   * Does nothing.
   *
   * @param listener the listener.
   */
  @Override
  public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) {
  }

  /**
   * Remove specified listener.
   * <p/>
   * Does nothing.
   *
   * @param listener the listener.
   */
  @Override
  public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) {
  }

  /**
   * Get the background editor highlighter.
   *
   * @return {@code null} as {@link AsciiDocPreviewEditor} does not require highlighting.
   */
  @Override
  @Nullable
  public BackgroundEditorHighlighter getBackgroundHighlighter() {
    return null;
  }

  /**
   * Get the current location.
   *
   * @return {@code null} as {@link AsciiDocPreviewEditor} is not navigable.
   */
  @Override
  @Nullable
  public FileEditorLocation getCurrentLocation() {
    return null;
  }

  /**
   * Get the structure view builder.
   *
   * @return TODO {@code null} as parsing/PSI is not implemented.
   */
  @Override
  @Nullable
  public StructureViewBuilder getStructureViewBuilder() {
    return null;
  }

  /**
   * Dispose the editor.
   */
  @Override
  public void dispose() {
    if (myPanel != null) {
      Disposer.dispose(myPanel);
      synchronized (this) {
        myPanel = detachOldPanelAndCreateAndAttachNewOne(document, tempImagesPath, myHtmlPanelWrapper, hint, myPanel, null, AsciiDocPreviewEditor.this::forceRefresh);
      }
    }
    Arrays.stream(myHtmlPanelWrapper.getComponentListeners()).forEach(l -> myHtmlPanelWrapper.removeComponentListener(l));
    AsciiDocWrapper.cleanupImagesPath(tempImagesPath);
  }

  void scrollToLine(int line) {
    targetLineNo = line;
    boolean executed = false;
    synchronized (lazyExecutor) {
      if (lazyExecutor.isIdle()) {
        lazyExecutor.execute(() -> {
          if (myPanel != null) {
            myPanel.scrollToLine(line, document.getLineCount());
          }
        });
        executed = true;
      }
    }
    if (!executed) {
      renderIfVisible();
    }
  }

  private class MyUpdatePanelOnSettingsChangedListener implements AsciiDocApplicationSettings.SettingsChangedListener {
    @Override
    public void onSettingsChange(@NotNull AsciiDocApplicationSettings settings) {
      ApplicationManager.getApplication().executeOnPooledThread(() -> {
        final AsciiDocHtmlPanelProvider newPanelProvider = retrievePanelProvider(settings);
        if (!mySwingAlarm.isDisposed()) {
          mySwingAlarm.addRequest(() -> {
            try {
              if (!mySwingAlarm.isDisposed()) {
                synchronized (this) {
                  myPanel = detachOldPanelAndCreateAndAttachNewOne(document, tempImagesPath, myHtmlPanelWrapper, hint, myPanel, newPanelProvider, AsciiDocPreviewEditor.this::forceRefresh);
                  forceRenderCycle(); // force a refresh of the preview by resetting the current memorized content
                }
                renderIfVisible();
              }
            } catch (Exception ex) {
              LOG.error("unhandled exception when preparing the preview", ex);
            }
          }, 0, ModalityState.stateForComponent(getComponent()));
        }
        AsciiDocProcessUtil.runInReadActionWithWriteActionPriority(() -> {
          reprocessAnnotations();
          AsciiDocDownloadNotificationProvider.hideNotification();

          // trigger re-parsing of content as language injection might have changed
          // TODO - doesn't work reliably yet when switching back-and-forth
          VirtualFile file = FileDocumentManager.getInstance().getFile(document);
          if (file != null) {
            ApplicationManager.getApplication().invokeLater(() -> {
              if (file.isValid()) {
                FileContentUtilCore.reparseFiles(file);
              }
            });
          }
        });
      });
    }
  }

  public Editor getEditor() {
    return editor;
  }

  public void setEditor(Editor editor) {
    this.editor = editor;
  }

  private class MyEditorColorsListener implements EditorColorsListener {
    @Override
    public void globalSchemeChange(@Nullable EditorColorsScheme scheme) {
      final AsciiDocApplicationSettings settings = AsciiDocApplicationSettings.getInstance();
      // reset contents in preview with latest CSS headers
      if (settings.getAsciiDocPreviewSettings().getPreviewTheme() == AsciiDocHtmlPanel.PreviewTheme.INTELLIJ) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
          forceRenderCycle();
          if (myPanel != null) {
            myPanel.setHtml("", Collections.emptyMap());
            renderIfVisible();
          }
        });
      }
    }
  }

  private class MyTrustChangedListener implements TrustedProjectsListener {
    @Override
    public void onProjectTrusted(@NotNull Project project) {
      // opening a project in non-trusted mode forces the SECURE mode on preview rendering
      // making the project trusted should therefore force re-rendering of the preview.
      ApplicationManager.getApplication().executeOnPooledThread(() -> {
        forceRenderCycle();
        AsciiDocHtmlPanel localPanel = myPanel;
        if (localPanel != null) {
          localPanel.setHtml("", Collections.emptyMap());
        }
        renderIfVisible();
      });
    }
  }

}
