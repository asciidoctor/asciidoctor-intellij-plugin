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
package org.asciidoc.intellij;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationGroup;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.io.output.ByteArrayOutputStream;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.apache.geronimo.gshell.io.SystemOutputHijacker;
import org.asciidoc.intellij.asciidoc.AntoraIncludeAdapter;
import org.asciidoc.intellij.asciidoc.FreemarkerIncludeProcessor;
import org.asciidoc.intellij.asciidoc.FreemarkerPreprocessor;
import org.asciidoc.intellij.asciidoc.AntoraReferenceAdapter;
import org.asciidoc.intellij.bibliography.AsciiDocBibliographyMacroProcessor;
import org.asciidoc.intellij.bibliography.AsciiDocCiteMacroProcessor;
import org.asciidoc.intellij.bibliography.PreviewBibliography;
import org.asciidoc.intellij.asciidoc.AttributesRetriever;
import org.asciidoc.intellij.asciidoc.PrependConfig;
import org.asciidoc.intellij.download.AsciiDocDownloaderUtil;
import org.asciidoc.intellij.editor.AsciiDocPreviewEditor;
import org.asciidoc.intellij.editor.javafx.PreviewStaticServer;
import org.asciidoc.intellij.editor.jcef.AsciiDocJCEFHtmlPanelProvider;
import org.asciidoc.intellij.editor.notification.IncompatiblePluginNotificationProvider;
import org.asciidoc.intellij.lexer.AsciiDocFreemarker;
import org.asciidoc.intellij.psi.AsciiDocAttributeDeclarationDummy;
import org.asciidoc.intellij.psi.AsciiDocUtil;
import org.asciidoc.intellij.psi.AttributeDeclaration;
import org.asciidoc.intellij.psi.search.AsciiDocAntoraPlaybookIndex;
import org.asciidoc.intellij.settings.AsciiDocApplicationSettings;
import org.asciidoc.intellij.threading.AsciiDocProcessUtil;
import org.asciidoc.intellij.ui.FileAccessProblem;
import org.asciidoctor.Asciidoctor;
import org.asciidoctor.Attributes;
import org.asciidoctor.AttributesBuilder;
import org.asciidoctor.Options;
import org.asciidoctor.OptionsBuilder;
import org.asciidoctor.SafeMode;
import org.asciidoctor.jruby.AsciidoctorJRuby;
import org.asciidoctor.jruby.internal.AsciidoctorCoreException;
import org.asciidoctor.log.LogHandler;
import org.asciidoctor.log.LogRecord;
import org.asciidoctor.log.Severity;
import org.intellij.lang.annotations.Language;
import org.jcodings.EncodingDB;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jruby.exceptions.IOError;
import org.jruby.exceptions.MainExitException;
import org.jruby.platform.Platform;
import org.jruby.util.ByteList;
import org.jruby.util.SafePropertyAccessor;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.asciidoc.intellij.psi.AsciiDocUtil.ANTORA_YML;
import static org.asciidoc.intellij.psi.AsciiDocUtil.ATTRIBUTES;
import static org.asciidoc.intellij.psi.AsciiDocUtil.CAPTURE_FILE_EXTENSION;
import static org.asciidoc.intellij.psi.AsciiDocUtil.STRIP_FILE_EXTENSION;
import static org.asciidoc.intellij.psi.AsciiDocUtil.findAntoraAttachmentsDirRelative;
import static org.asciidoc.intellij.psi.AsciiDocUtil.findAntoraExamplesDir;
import static org.asciidoc.intellij.psi.AsciiDocUtil.findAntoraImagesDirRelative;
import static org.asciidoc.intellij.psi.AsciiDocUtil.findAntoraModuleDir;
import static org.asciidoc.intellij.psi.AsciiDocUtil.findAntoraPagesDir;
import static org.asciidoc.intellij.psi.AsciiDocUtil.findAntoraPartials;
import static org.asciidoc.intellij.psi.AsciiDocUtil.findSpringRestDocSnippets;

/**
 * @author Julien Viet
 */
public class AsciiDocWrapper {

  private static final String GROUP_ID = "asciidoctor";
  /**
   * Base directory to look up includes.
   */
  private File fileBaseDir;
  private String name;

  private static final ReentrantLock LOCK = new ReentrantLock();

  public static NotificationGroup getNotificationGroup() {
    NotificationGroup notificationGroup = NotificationGroupManager
      .getInstance()
      .getNotificationGroup(GROUP_ID);
    if (notificationGroup == null) {
      // plugin might still be dynamically registering
      // see: https://github.com/asciidoctor/asciidoctor-intellij-plugin/issues/779
      notificationGroup = ApplicationManager.getApplication().runReadAction((Computable<NotificationGroup>) () -> NotificationGroupManager
        .getInstance()
        .getNotificationGroup(GROUP_ID));
    }
    return notificationGroup;
  }

  private static class MaxHashMap extends LinkedHashMap<String, Asciidoctor> {
    @Override
    protected boolean removeEldestEntry(Map.Entry<String, Asciidoctor> eldest) {
      // cache up to three instances (for example: javafx, pdf, spring-restdocs)
      if (this.size() > 3) {
        eldest.getValue().shutdown();
        return true;
      } else {
        return false;
      }
    }
  }

  private static final MaxHashMap INSTANCES = new MaxHashMap();

  private static boolean shutdown = false;

  private static PrependConfig prependConfig;

  private static AntoraIncludeAdapter antoraIncludeAdapter;
  private static final FreemarkerIncludeProcessor FREEMARKER_INCLUDE_PROCESSOR = new FreemarkerIncludeProcessor();
  private static final FreemarkerPreprocessor FREEMARKER_PREPROCESSOR = new FreemarkerPreprocessor();

  @Nullable
  private static AttributesRetriever attributesRetriever;

  private static final com.intellij.openapi.diagnostic.Logger LOG =
    com.intellij.openapi.diagnostic.Logger.getInstance(AsciiDocWrapper.class);

  public static String checkUnloadPlugin() {
    lock();
    try {
      if (!INSTANCES.isEmpty()) {
        return "expecting JRuby classloader issues, don't allow unloading";
      }
    } finally {
      unlock();
    }
    return null;
  }

  @SuppressWarnings("DoNotCall")
  public static void beforePluginUnload() {
    LOG.info("shutting down Asciidoctor instances");
    lock();
    try {
      shutdown = true;
      LOG.info("about to shutdown " + INSTANCES.size() + " instances");
      INSTANCES.forEach((key, value) -> {
        value.unregisterAllExtensions();
        value.close();
      });
      LOG.info("all instances shut down");
      INSTANCES.clear();
      if (SystemOutputHijacker.isInstalled()) {
        SystemOutputHijacker.uninstall();
      }
      try {
        Class<?> shutdownHooks = Class.forName("java.lang.ApplicationShutdownHooks");
        Field fieldHooks = shutdownHooks.getDeclaredField("hooks");
        fieldHooks.setAccessible(true);
        @SuppressWarnings("unchecked")
        IdentityHashMap<Thread, Thread> hooks = (IdentityHashMap<Thread, Thread>) fieldHooks.get(null);
        List<Thread> jrubyShutdownThreads = hooks.keySet().stream().filter(thread -> thread.getClass().getName().startsWith("org.jruby.util.JRubyClassLoader")).collect(Collectors.toList());
        jrubyShutdownThreads.forEach(thread -> {
          // as we want to run this shutdown thing now until it completes
          // noinspection CallToThreadRun
          thread.run();
          Runtime.getRuntime().removeShutdownHook(thread);
        });
      } catch (ClassNotFoundException | NoSuchFieldException | IllegalAccessException e) {
        LOG.error("unable to de-register shutdown hook", e);
      }
      attributesRetriever = null;
      antoraIncludeAdapter = null;
      prependConfig = null;
      System.gc();
      // still, this is not enough; there are dangling ThreadLocals like "org.jruby.Ruby$FStringEqual"
      // in addition to that: classes are marked at "Held by JVM" and not unloaded. Reason is unknown, maybe
      // "custom class loaders when they are in the process of loading classes" as of
      // https://www.yourkit.com/docs/java/help/gc_roots.jsp
    } finally {
      unlock();
    }
  }

  /**
   * Update file name and folder. File name might change if file is renamed or moved.
   */
  public void updateFileName(File fileBaseDir, String name) {
    this.fileBaseDir = fileBaseDir;
    this.name = name;
  }

  /**
   * Images directory.
   */
  @Nullable
  private final Path imagesPath;
  private final String root;
  private final Project project;

  public AsciiDocWrapper(Project project, VirtualFile fileBaseDir, @Nullable Path imagesPath, String name) {
    if (fileBaseDir != null) {
      // parent will be null if we use Language Injection and Fragment Editor
      this.fileBaseDir = new File(fileBaseDir.getPath());
    } else {
      this.fileBaseDir = new File("");
    }
    VirtualFile rootForFile = AsciiDocUtil.getRootForFile(project, fileBaseDir);
    String root;
    if (rootForFile != null) {
      root = rootForFile.getPath();
    } else {
      // This might be a file outside a project root
      root = project.getBasePath();
    }
    this.root = root;
    this.imagesPath = imagesPath;
    this.name = name;
    this.project = project;
  }

  @SuppressWarnings("checkstyle:MethodLength")
  private Asciidoctor initWithExtensions(List<String> extensions, boolean springRestDocs, FileType format) {
    if (shutdown) {
      throw new ProcessCanceledException();
    }
    boolean extensionsEnabled;
    AsciiDocApplicationSettings asciiDocApplicationSettings = AsciiDocApplicationSettings.getInstance();
    if (!extensions.isEmpty()) {
      asciiDocApplicationSettings.setExtensionsPresent(root, true);
    }
    String md;
    if (Boolean.TRUE.equals(asciiDocApplicationSettings.getExtensionsEnabled(project, root))) {
      extensionsEnabled = true;
      md = calcMd(root, extensions);
    } else {
      extensionsEnabled = false;
      md = calcMd(root, Collections.emptyList());
    }
    if (springRestDocs) {
      md = md + ".restdoc";
    }
    if (asciiDocApplicationSettings.getAsciiDocPreviewSettings().isEnableBuiltInMermaid()) {
      md = md + ".mermaid";
    }
    if (format == FileType.JAVAFX || format == FileType.JCEF || format == FileType.HTML || format == FileType.BROWSER || format == FileType.DOCX) {
      // special ruby extensions and the attributes retriever are loaded for these formats, don't share the instance with PDF
      md = md + "." + format.name();
    }
    boolean krokiEnabled = AsciiDocApplicationSettings.getInstance().getAsciiDocPreviewSettings().isKrokiEnabled();
    if (krokiEnabled) {
      md = md + ".kroki";
    }
    boolean diagramPresent = isDiagramPresent();
    if (diagramPresent) {
      md = md + ".diagram";
    }
    boolean pdfPresent = isPdfPresent();
    if (pdfPresent) {
      md = md + ".pdf";
    }
    Asciidoctor asciidoctor = INSTANCES.get(md);
    if (asciidoctor == null) {
      ByteArrayOutputStream boasOut = new ByteArrayOutputStream();
      ByteArrayOutputStream boasErr = new ByteArrayOutputStream();
      SystemOutputHijacker.install();
      SystemOutputHijacker.register(new PrintStream(boasOut), new PrintStream(boasErr));
      LogHandler logHandler = new IntellijLogHandler("initialize");
      String oldEncoding = null;
      if (Platform.IS_WINDOWS) {
          /* There is an initialization procedure in Ruby.java that will abort
             when the encoding in file.encoding is not known to JRuby. Therefore default to UTF-8 in this case
             as a most sensible default. */
        String encoding = System.getProperty("file.encoding", "UTF-8");
        ByteList bytes = ByteList.create(encoding);
        EncodingDB.Entry entry = EncodingDB.getEncodings().get(bytes.getUnsafeBytes(), bytes.getBegin(), bytes.getBegin() + bytes.getRealSize());
        if (entry == null) {
          entry = EncodingDB.getAliases().get(bytes.getUnsafeBytes(), bytes.getBegin(), bytes.getBegin() + bytes.getRealSize());
        }
        if (entry == null) {
          // this happens for example with -Dfile.encoding=MS949 (Korean?)
          oldEncoding = encoding;
          LOG.warn("unsupported encoding " + encoding + " in JRuby, defaulting to UTF-8");
          System.setProperty("file.encoding", "UTF-8");
        }
      }
      try {
        asciidoctor = createInstance(extensionsEnabled ? extensions : Collections.emptyList());
        asciidoctor.registerLogHandler(logHandler);
        // require openssl library here to enable download content via https
        // requiring it later after other libraries have been loaded results in "undefined method `set_params' for #<OpenSSL::SSL::SSLContext"
        asciidoctor.requireLibrary("openssl");
        // before the config is prepended, as the lines of the template are replaced
        asciidoctor.javaExtensionRegistry().preprocessor(FREEMARKER_PREPROCESSOR);
        asciidoctor.javaExtensionRegistry().preprocessor(prependConfig);
        asciidoctor.javaExtensionRegistry().includeProcessor(FREEMARKER_INCLUDE_PROCESSOR);
        asciidoctor.javaExtensionRegistry().includeProcessor(antoraIncludeAdapter);
        if (format == FileType.JAVAFX || format == FileType.HTML || format == FileType.JCEF || format == FileType.DOCX || format == FileType.BROWSER) {
          asciidoctor.javaExtensionRegistry().postprocessor(attributesRetriever);
        }
        // disable JUL logging of captured messages
        // https://github.com/asciidoctor/asciidoctorj/issues/669
        Logger.getLogger("asciidoctor").setUseParentHandlers(false);

        if (format == FileType.JCEF || format == FileType.BROWSER || format == FileType.HTML) {
          // 'tabs-sync-option' ensures that the preview keeps the state of the tabs when editing
          asciidoctor.requireLibrary("asciidoctor-tabs");
        }

        if (!krokiEnabled && diagramPresent) {
          asciidoctor.requireLibrary("asciidoctor-diagram");
        } else if (!diagramPresent) {
          try (InputStream is = this.getClass().getResourceAsStream("/diagram-placeholder.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script diagram-placeholder.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        }

        if (format == FileType.JAVAFX || format == FileType.JCEF) {
          try (InputStream is = this.getClass().getResourceAsStream("/sourceline-treeprocessor.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script sourceline-treeprocessor.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is).treeprocessor("SourceLineTreeProcessor");
          }
        }

        if (format == FileType.JAVAFX && diagramPresent) {
          try (InputStream is = this.getClass().getResourceAsStream("/plantuml-png-patch.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script plantuml-png-patch.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        } else if ((format == FileType.HTML || format == FileType.DOCX) && diagramPresent && !krokiEnabled) {
          try (InputStream is = this.getClass().getResourceAsStream("/diagram-imagesoutdir-patch.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script diagram-imagesoutdir-patch.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        } else if (format == FileType.JCEF && diagramPresent) {
          try (InputStream is = this.getClass().getResourceAsStream("/plantuml-patch.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script plantuml-patch.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        }
        if (format.backend.equals("html5")) {
          // the preview of citations and the bibliography, only for HTML
          asciidoctor.javaExtensionRegistry().inlineMacro(new AsciiDocCiteMacroProcessor());
          asciidoctor.javaExtensionRegistry().blockMacro(new AsciiDocBibliographyMacroProcessor());
          try (InputStream is = this.getClass().getResourceAsStream("/html5-antora.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script html5-antora.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        } else if (format.backend.equals("pdf")) {
          try (InputStream is = this.getClass().getResourceAsStream("/pdf-antora.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script pdf-antora.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        } else if (format.backend.equals("docbook5")) {
          try (InputStream is = this.getClass().getResourceAsStream("/docbook5-antora.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script docbooc5-antora.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        }

        if (springRestDocs) {
          try (InputStream is = this.getClass().getResourceAsStream("/springrestdoc-operation-blockmacro.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script springrestdoc-operation-blockmacro.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        }

        if (krokiEnabled) {
          try (InputStream is = this.getClass().getResourceAsStream("/kroki-extension.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script kroki-extension.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
          // Antora support for Kroki: resolve example$ resource ids used as diagram block macro targets
          // (no-op outside an Antora module). Must load after kroki-extension.rb as it prepends onto its classes.
          try (InputStream is = this.getClass().getResourceAsStream("/kroki-antora.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script kroki-antora.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
          // Placeholders for Kroki diagrams the preview cannot render (unresolvable target, missing include
          // file), linking to the diagram source instead of failing the page or rendering a silently degraded
          // diagram. Must load after kroki-antora.rb.
          try (InputStream is = this.getClass().getResourceAsStream("/kroki-placeholder.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script kroki-placeholder.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        }

        if (format.backend.equals("html5") && asciiDocApplicationSettings.getAsciiDocPreviewSettings().isEnableBuiltInMermaid()) {
          try (InputStream is = this.getClass().getResourceAsStream("/mermaid-extension.rb")) {
            if (is == null) {
              throw new RuntimeException("unable to load script mermaid-extension.rb");
            }
            asciidoctor.rubyExtensionRegistry().loadClass(is);
          }
        }

        if (extensionsEnabled) {
          for (String extension : extensions) {
            if (extension.toLowerCase(Locale.ROOT).endsWith(".rb")) {
              asciidoctor.rubyExtensionRegistry().requireLibrary(extension);
            }
          }
        }
        INSTANCES.put(md, asciidoctor);
      } catch (IOException e) {
        throw new RuntimeException(e);
      } finally {
        if (oldEncoding != null) {
          System.setProperty("file.encoding", oldEncoding);
        }
        if (asciidoctor != null) {
          asciidoctor.unregisterLogHandler(logHandler);
        }
        SystemOutputHijacker.deregister();
        SystemOutputHijacker.uninstall();
        notify(boasOut, boasErr, Collections.emptyList());
      }
    }
    return asciidoctor;
  }

  private boolean isDiagramPresent() {
    boolean diagramPresent = AsciiDocDownloaderUtil.downloadCompleteAsciidoctorJDiagram();
    if (!diagramPresent) {
      // try to find it in the class path for tests
      try (InputStream is = this.getClass().getResourceAsStream("/gems/asciidoctor-diagram-" +
        AsciiDocDownloaderUtil.ASCIIDOCTORJ_DIAGRAM_VERSION + "/lib/asciidoctor-diagram.rb")) {
        if (is != null) {
          diagramPresent = true;
        }
      } catch (IOException ex) {
        throw new RuntimeException("unable to open stream", ex);
      }
    }
    return diagramPresent;
  }

  private boolean isPdfPresent() {
    boolean pdfPresent = AsciiDocDownloaderUtil.getAsciidoctorJPdfFile().exists();
    if (!pdfPresent) {
      // try to find it in the class path for tests
      try (InputStream is = this.getClass().getResourceAsStream("/gems/asciidoctor-pdf-" +
        AsciiDocDownloaderUtil.ASCIIDOCTORJ_PDF_VERSION + "/lib/asciidoctor-pdf.rb")) {
        if (is != null) {
          pdfPresent = true;
        }
      } catch (IOException ex) {
        throw new RuntimeException("unable to open stream", ex);
      }
    }
    return pdfPresent;
  }

  /**
   * Create an instance of Asciidoctor.
   */
  private Asciidoctor createInstance(List<String> extensions) {
    ClassLoader cl = this.getClass().getClassLoader();
    List<URL> urls = new ArrayList<>();
    try {
      File file1 = AsciiDocDownloaderUtil.getAsciidoctorJPdfFile();
      if (file1.exists()) {
        urls.add(file1.toURI().toURL());
      }
      if (AsciiDocDownloaderUtil.downloadCompleteAsciidoctorJDiagram()) {
        File file2 = AsciiDocDownloaderUtil.getAsciidoctorJDiagramFile();
        if (file2.exists()) {
          urls.add(file2.toURI().toURL());
        }
        // must be before the JAR with the bundled PlantUML to take precedence
        File plantumlLgpl = AsciiDocDownloaderUtil.getPlantumlLgplFile();
        if (plantumlLgpl.exists()) {
          urls.add(plantumlLgpl.toURI().toURL());
        }
        File file3 = AsciiDocDownloaderUtil.getAsciidoctorJDiagramPlantumlFile();
        if (file3.exists()) {
          urls.add(file3.toURI().toURL());
        }
        File file4 = AsciiDocDownloaderUtil.getAsciidoctorJDiagramDitaaminiFile();
        if (file4.exists()) {
          urls.add(file4.toURI().toURL());
        }
        File file5 = AsciiDocDownloaderUtil.getAsciidoctorJDiagramBatikFile();
        if (file5.exists()) {
          urls.add(file5.toURI().toURL());
        }
        File file6 = AsciiDocDownloaderUtil.getAsciidoctorJDiagramJSyntraxFile();
        if (file6.exists()) {
          urls.add(file6.toURI().toURL());
        }
      }
    } catch (MalformedURLException e) {
      throw new RuntimeException("unable to add JAR AsciidoctorJ to class path", e);
    }
    File tempDirectory = null;
    for (String extension : extensions) {
      if (extension.toLowerCase(Locale.ROOT).endsWith(".jar")) {
        File jar = new File(extension);
        try {
          if (jar.exists()) {
            // copy JAR to temporary folder to avoid locking the original file on Windows
            if (tempDirectory == null) {
              tempDirectory = Files.createTempDirectory("asciidoctor-intellij").toFile();
            }
            File target = new File(tempDirectory, jar.getName());
            FileUtils.copyFile(jar, target);
            urls.add(target.toURI().toURL());
          }
        } catch (MalformedURLException e) {
          throw new RuntimeException("unable to add JAR '" + extension + "' AsciidoctorJ to class path", e);
        } catch (IOException e) {
          throw new RuntimeException("unable to create temporary folder");
        }
      }
    }

    if (urls.size() > 0) {
      cl = new URLClassLoader(urls.toArray(new URL[]{}), cl);
    } else if (cl instanceof URLClassLoader) {
      // Wrap an existing URLClassLoader with an empty list to prevent scanning of JARs by Ruby Runtime during Unit Tests.
      cl = new URLClassLoader(new URL[]{}, cl);
    }

    ClassLoader oldCl = Thread.currentThread().getContextClassLoader();
    try {
      // set classloader for current thread as otherwise JRubyAsciidoctor#processRegistrations() will not register extensions
      Thread.currentThread().setContextClassLoader(cl);
      AsciidoctorJRuby asciidoctorJRuby = AsciidoctorJRuby.Factory.create(cl);

      /* initialize these lazily, as they call service loader things */
      // TODO: have one instance matching each Asciidoctor instance we're using?
      if (prependConfig == null) {
        prependConfig = new PrependConfig();
      }
      if (antoraIncludeAdapter == null) {
        antoraIncludeAdapter = new AntoraIncludeAdapter();
      }
      if (attributesRetriever == null) {
        attributesRetriever = new AttributesRetriever();
      }

      return asciidoctorJRuby;
    } finally {
      Thread.currentThread().setContextClassLoader(oldCl);
    }

  }

  /**
   * Calculate a hash for the extensions.
   * Hash will change if the project has been changed, of the contents of files have changed.
   * This will also include all files in subdirectories of the extension when creating the hash.
   */
  String calcMd(String projectBasePath, List<String> extensions) {
    try {
      MessageDigest md = MessageDigest.getInstance("MD5");
      md.update(projectBasePath.getBytes(StandardCharsets.UTF_8));
      List<Path> folders = new ArrayList<>();
      for (String s : extensions) {
        try {
          try (InputStream is = new FileInputStream(s)) {
            updateDigest(is, md);
          }
          Path parent = FileSystems.getDefault().getPath(s).getParent();
          if (!folders.contains(parent)) {
            folders.add(parent);
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(parent, Files::isDirectory)) {
              for (Path p : stream) {
                scanForRubyFiles(p, md);
              }
            }
          }
        } catch (IOException e) {
          throw new RuntimeException("unable to read file", e);
        }
      }
      byte[] mdbytes = md.digest();
      StringBuilder sb = new StringBuilder();
      for (byte mdbyte : mdbytes) {
        sb.append(Integer.toString((mdbyte & 0xff) + 0x100, 16).substring(1));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new RuntimeException("unknown hash", e);
    }
  }

  private void scanForRubyFiles(Path path, MessageDigest md) throws IOException {
    try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
      for (Path p : stream) {
        if (Files.isDirectory(p)) {
          scanForRubyFiles(p, md);
        }
        if (Files.isRegularFile(p) && Files.isReadable(p)) {
          try (InputStream is = Files.newInputStream(p)) {
            updateDigest(is, md);
          }
        }
      }
    }
  }

  private static void updateDigest(InputStream input, MessageDigest digest) throws IOException {
    byte[] buffer = new byte[8192];
    int bytesRead;
    while ((bytesRead = input.read(buffer)) != -1) {
      digest.update(buffer, 0, bytesRead);
    }
  }

  private void notify(ByteArrayOutputStream boasOut, ByteArrayOutputStream boasErr, List<LogRecord> logRecords) {
    notify(boasOut, boasErr, logRecords,
      !AsciiDocApplicationSettings.getInstance().getAsciiDocPreviewSettings().isShowAsciiDocWarningsAndErrorsInEditor());
  }

  public void notifyAlways(ByteArrayOutputStream boasOut, ByteArrayOutputStream
    boasErr, List<LogRecord> logRecords) {
    notify(boasOut, boasErr, logRecords, true);
  }

  private void notify(ByteArrayOutputStream boasOut, ByteArrayOutputStream boasErr, List<LogRecord> logRecords,
                      boolean logAll) {
    String out = boasOut.toString(StandardCharsets.UTF_8);
    String err = boasErr.toString(StandardCharsets.UTF_8);
    // this is reported by com.intellij.util.lang.ZipResourceFile when loading JRuby libraries
    // see: https://youtrack.jetbrains.com/issue/IDEA-264777
    err = err.replaceAll("(WARN: )?Do not use URL connection as JarURLConnection\r?\n", "");
    out = out.replaceAll("(WARN: )?Do not use URL connection as JarURLConnection\r?\n", "");
    if (logAll) {
      // logRecords will not be handled in the org.asciidoc.intellij.annotator.ExternalAnnotator
      for (LogRecord logRecord : logRecords) {
        if (logRecord.getSeverity() == Severity.DEBUG) {
          continue;
        }
        new IntellijLogHandler(name).log(logRecord);
      }
    }
    if (out.length() > 0) {
      Notification notification = AsciiDocWrapper.getNotificationGroup().createNotification("Message during rendering " + name, out,
        NotificationType.INFORMATION);
      notification.setImportant(false);
      Notifications.Bus.notify(notification);
    }
    if (err.length() > 0) {
      Notification notification = AsciiDocWrapper.getNotificationGroup().createNotification("Error during rendering " + name, err,
        NotificationType.INFORMATION);
      notification.setImportant(true);
      Notifications.Bus.notify(notification);
    }
  }

  /**
   * Create a temporary image page. Use with folder of document parent.
   * Keep this for a while to allow Asciidoclet plugin to update.
   *
   * @deprecated use {@link #tempImagesPath(Path, Project)} instead
   */
  @Deprecated
  @SuppressWarnings("InlineMeSuggester")
  public static Path tempImagesPath() {
    return tempImagesPath(null, null);
  }

  /**
   * Same as {@link #tempImagesPath(Path, Project)}, but takes the document's folder as a virtual file.
   * If it is not a writable folder on the local file system (for example inside an archive), a folder in the system's temporary folder is used.
   */
  @Nullable
  public static Path tempImagesPathForFolder(@Nullable VirtualFile parent, @Nullable Project project) {
    Path path = null;
    if (parent != null && parent.isInLocalFileSystem()) {
      path = parent.getFileSystem().getNioPath(parent);
      if (path != null && !Files.isWritable(path)) {
        path = null;
      }
    }
    return tempImagesPath(path, project);
  }

  /**
   * Call this method to create in UNSAFE mode a fresh temporary folder that will be used for temporary files when running Asciidoctor, or a relative folder to the parent in any other mode.
   * This handles the situation that a temporary folder that is not a sub-folder of the document's parent can't be read from or written to when
   * the mode is not UNSAFE.
   */
  @Nullable
  public static Path tempImagesPath(Path parent, @Nullable Project project) {
    Path tempImagesPath = null;
    final AsciiDocApplicationSettings settings = AsciiDocApplicationSettings.getInstance();
    if (settings.getAsciiDocPreviewSettings().getSafeMode(project) != SafeMode.UNSAFE && parent != null) {
      tempImagesPath = parent.resolve(".asciidoctor/images");
    } else {
      try {
        tempImagesPath = Files.createTempDirectory("asciidoctor-intellij");
      } catch (IOException ex) {
        String message = "Can't create temp folder to render images: " + ex.getMessage();
        Notification notification = AsciiDocWrapper.getNotificationGroup()
          .createNotification("Error rendering asciidoctor", message, NotificationType.ERROR);
        // increase event log counter
        notification.setImportant(true);
        Notifications.Bus.notify(notification);
      }
    }
    return tempImagesPath;
  }

  public static void cleanupImagesPath(Path tempImagesPath) {
    if (tempImagesPath != null && !tempImagesPath.endsWith(Path.of(".asciidoctor", "images"))) {
      try {
        FileUtils.deleteDirectory(tempImagesPath.toFile());
      } catch (IOException ex) {
        com.intellij.openapi.diagnostic.Logger.getInstance(AsciiDocPreviewEditor.class).warn("could not remove temp folder", ex);
      }
    }
  }

  @NotNull
  public static @Language("asciidoc")
  String config(Document document, Project project) {
    VirtualFile currentFile = FileDocumentManager.getInstance().getFile(document);
    return config(currentFile, project);
  }

  @NotNull
  public static @Language("asciidoc")
  String config(VirtualFile currentFile, Project project) {
    StringBuilder tempContent = new StringBuilder();
    Collection<VirtualFile> roots = AsciiDocUtil.getRoots(project);
    if (currentFile != null) {
      VirtualFile folder = currentFile.getParent();
      if (folder != null) {
        while (true) {
          for (String configName : new String[]{".asciidoctorconfig", ".asciidoctorconfig.adoc"}) {
            VirtualFile configFile = folder.findChild(configName);
            if (configFile != null &&
              !currentFile.equals(configFile)) {
              final VirtualFile folderFinal = folder;
              AsciiDocProcessUtil.runInReadActionWithWriteActionPriority(() -> {
                Document config = FileDocumentManager.getInstance().getDocument(configFile);
                if (config != null) {
                  // TODO: for traceability add current file name as a comment
                  // prepend the new config, followed by two newlines to avoid sticking-together content
                  tempContent.insert(0, "\n\n");
                  tempContent.insert(0, config.getText());
                  // prepend the location of the config file
                  tempContent.insert(0, ":asciidoctorconfigdir: " + folderFinal.getCanonicalPath() + "\n\n");
                }
              });
            }
          }
          if (roots.contains(folder)) {
            break;
          }
          folder = folder.getParent();
          if (folder == null) {
            break;
          }
        }
      }
    }
    return tempContent.toString();
  }

  @FunctionalInterface
  public interface Notifier {
    void notify(ByteArrayOutputStream boasOut, ByteArrayOutputStream boasErr, List<LogRecord> logRecords);
  }

  public String render(@Language("asciidoc") String text, List<String> extensions) {
    return render(text, "", extensions, this::notify);
  }

  public String render(@Language("asciidoc") String text, String config, List<String> extensions) {
    return render(text, config, extensions, this::notify);
  }

  public String render(@Language("asciidoc") String text, String config, List<String> extensions, Notifier notifier) {
    final AsciiDocApplicationSettings settings = AsciiDocApplicationSettings.getInstance();
    FileType fileType;
    if (settings.getAsciiDocPreviewSettings().getHtmlPanelProviderInfo().getClassName().equals(AsciiDocJCEFHtmlPanelProvider.class.getName())) {
      fileType = FileType.JCEF;
    } else {
      fileType = FileType.JAVAFX;
    }
    return render(text, config, extensions, notifier, fileType);
  }

  public String render(@Language("asciidoc") String text,
                       String config,
                       List<String> extensions,
                       Notifier notifier,
                       FileType format) {
    // FreeMarker templates, like the guides of the Keycloak project, contain directives that Asciidoctor doesn't know
    File templateFile = new File(fileBaseDir, name);
    File templateBoundary = FreemarkerIncludeProcessor.findBoundary(project, templateFile);
    text = AsciiDocFreemarker.neutralize(text, templateFile, templateBoundary);
    VirtualFile springRestDocsSnippets = findSpringRestDocSnippets(
      project,
      LocalFileSystem.getInstance().findFileByIoFile(fileBaseDir)
    );
    VirtualFile antoraModuleDir = findAntoraModuleDir(
      project,
      LocalFileSystem.getInstance().findFileByIoFile(fileBaseDir)
    );
    Collection<AttributeDeclaration> attributes = populateAntoraAttributes(project, fileBaseDir, antoraModuleDir);
    attributes.addAll(populateDocumentAttributes(fileBaseDir, name));
    lock();
    try {
      if (shutdown) {
        throw new ProcessCanceledException();
      }
      CollectingLogHandler logHandler = new CollectingLogHandler();
      ByteArrayOutputStream boasOut = new ByteArrayOutputStream();
      ByteArrayOutputStream boasErr = new ByteArrayOutputStream();
      // SystemOutputHijacker.register(new PrintStream(boasOut), new PrintStream(boasErr));
      try {
        Asciidoctor asciidoctor = initWithExtensions(extensions, springRestDocsSnippets != null, format);
        asciidoctor.registerLogHandler(logHandler);
        prependConfig.setConfig(config);
        antoraIncludeAdapter.setAntoraDetails(project, antoraModuleDir, fileBaseDir, name);
        // the processor is shared by all projects, set its details only while holding the lock
        FREEMARKER_INCLUDE_PROCESSOR.setBoundary(templateBoundary);
        AntoraReferenceAdapter.setAntoraDetails(project, antoraModuleDir, fileBaseDir, name);
        PreviewBibliography.setPageText(text);
        try {
          return "<div id=\"content\"" + (antoraModuleDir != null ? " class=\"doc\"" : "") + ">\n" + asciidoctor.convert(text,
            getDefaultOptions(format, springRestDocsSnippets, attributes)) + "\n</div>";
        } finally {
          prependConfig.setConfig("");
          PreviewBibliography.setPageText(null);
          antoraIncludeAdapter.setAntoraDetails(null, null, null, null);
          FREEMARKER_INCLUDE_PROCESSOR.setBoundary(null);
          asciidoctor.unregisterLogHandler(logHandler);
        }
      } catch (ProcessCanceledException ex) {
        // ProcessCanceledException: reading interrupted by event dispatch thread
        throw ex;
      } catch (Exception | AssertionError | ServiceConfigurationError ex) {
        boolean exceptionInLog = checkIfExceptionShouldAppearInLog(ex);
        if (exceptionInLog) {
          logHandler.log(new LogRecord(Severity.FATAL, ex.getMessage()));
          LOG.warn("unable to render AsciiDoc document", ex);
        }
        StringBuilder response = new StringBuilder();
        response.append("<div id=\"content\"><p>unable to render AsciiDoc document</p>");
        Throwable t = ex;
        do {
          response.append("<p style='white-space: pre-wrap;'>").append(t.getClass().getCanonicalName()).append(": ").append(
            StringEscapeUtils.escapeHtml4(t.getMessage())
          );
          if (t instanceof MainExitException && t.getMessage().startsWith("unknown encoding name")) {
            response.append("<p>Either your local encoding is not supported by JRuby, or you passed an unrecognized value to the Java property 'file.encoding' either in the IntelliJ options file or via the JAVA_TOOL_OPTION environment variable.");
            String property = SafePropertyAccessor.getProperty("file.encoding", null);
            response.append("<p>encoding passed by system property 'file.encoding': ").append(property);
            response.append("<p>available encodings (excluding aliases): ");
            EncodingDB.getEncodings().forEach(entry -> response.append(entry.getEncoding().getCharsetName()).append(" "));
          }
          if (IncompatiblePluginNotificationProvider.isIncompatiblePluginIntelliJScriptingInstalled()) {
            response.append("<p>The plugin <b>IntelliJ Scripting: Ruby</b> is installed which is incompatible with the AsciiDoc plugin.");
            response.append("<p>Disable or uninstall the plugin <b>IntelliJ Scripting: Ruby</b> and restart the IDE to fix this.");
          }
          t = t.getCause();
        } while (t != null);
        if (exceptionInLog) {
          response.append("<p>(the full exception stack trace is available in the IDE's log file. Visit menu item 'Help | Show Log in Explorer' to see the log)");
        }
        response.append("</div>");
        return response.toString();
      } finally {
        // SystemOutputHijacker.deregister();
        notifier.notify(boasOut, boasErr, logHandler.getLogRecords());
      }
    } finally {
      unlock();
    }
  }

  private static boolean isFreemarkerTemplate(File file) {
    try {
      return AsciiDocFreemarker.isTemplate(Files.readString(file.toPath(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      return false;
    }
  }

  /**
   * Don't log full exception and stack trace to IDE's log for well known exceptions that already include enough content.
   */
  private boolean checkIfExceptionShouldAppearInLog(Throwable ex) {
    return ex.getMessage() == null || !ex.getMessage().contains("PlantUML preprocessing failed");
  }

  private Collection<AttributeDeclaration> populateDocumentAttributes(File fileBaseDir, String name) {
    Collection<AttributeDeclaration> attributes = new ArrayList<>();
    attributes.add(new AsciiDocAttributeDeclarationDummy("docname", name.replaceAll(STRIP_FILE_EXTENSION, "")));
    if (name.contains(".")) {
      attributes.add(new AsciiDocAttributeDeclarationDummy("docfilesuffix", name.replaceAll(CAPTURE_FILE_EXTENSION, "$2")));
    }
    attributes.add(new AsciiDocAttributeDeclarationDummy("docfile", new File(fileBaseDir, name).getAbsolutePath()));
    attributes.add(new AsciiDocAttributeDeclarationDummy("docdir", fileBaseDir.getAbsolutePath()));
    return attributes;
  }

  private static int validateAccess() {
    /* This class will lock on AsciiDoc.java so that only one instance of Asciidoctor is running at any time. This
    allows re-using the instances that are expensive to create (both in terms of memory and cpu seconds).
    When rendering an AsciiDoc document, this requires read-access to document for example to resolve Antora information
    or includes.
    By ensuring no previous read or write lock exists, this avoids the following dead-lock situation:
    process 1: waiting for write lock, allowing no-one else to acquire a read lock -> will not proceed due to 3
    process 2: already acquired AsciiDoc lock, running AsciiDoctor rendering and waiting for a read-lock -> will not proceed due to 1
    process 3: already acquired read-lock, now waiting for AsciiDoc lock -> will not proceed due to 2
     */
    if (ApplicationManager.getApplication().isWriteAccessAllowed()) {
      throw new IllegalStateException("no write access should be allowed here as it might cause a deadlock");
    }
    if (ApplicationManager.getApplication().isUnitTestMode()) {
      // in unit test mode there is always read-access allowed
      return 0;
    }
    if (ApplicationManager.getApplication().isReadAccessAllowed()) {
      // the AsciiDocJavaDocInfoGenerator will get here with an existing ReadLock, use a timeout here to avoid a deadlock.
      Set<StackTraceElement> nonblocking = Arrays.stream(Thread.currentThread().getStackTrace()).filter(stackTraceElement ->
        stackTraceElement.getClassName().endsWith("AsciiDocJavaDocInfoGenerator") ||
          stackTraceElement.getClassName().contains("AsciiDocHandleUnloadActivity") ||
          stackTraceElement.getClassName().endsWith("AsciidocletJavaDocInfoGenerator")
      ).collect(Collectors.toSet());
      if (nonblocking.size() > 0) {
        return 20;
      }
      throw new IllegalStateException("no read access should be allowed here as it might cause a deadlock");
    }
    return 0;
  }

  public boolean convertTo(File file, String config, List<String> extensions, FileType format) {
    return convertTo(file, config, extensions, format, null);
  }

  /**
   * Convert a file.
   *
   * @param toDir folder to write the output to, or null to write it next to the file
   */
  public boolean convertTo(File file, String config, List<String> extensions, FileType format, @Nullable Path toDir) {
    VirtualFile springRestDocsSnippets = findSpringRestDocSnippets(
      project,
      LocalFileSystem.getInstance().findFileByIoFile(fileBaseDir));
    VirtualFile antoraModuleDir = findAntoraModuleDir(
      project,
      LocalFileSystem.getInstance().findFileByIoFile(fileBaseDir)
    );
    Collection<AttributeDeclaration> attributes = populateAntoraAttributes(project, fileBaseDir, antoraModuleDir);
    // look up the boundary before taking the lock, as it requires a read action
    File templateBoundary = FreemarkerIncludeProcessor.findBoundary(project, file);

    lock();
    try {
      if (shutdown) {
        throw new ProcessCanceledException();
      }
      CollectingLogHandler logHandler = new CollectingLogHandler();
      ByteArrayOutputStream boasOut = new ByteArrayOutputStream();
      ByteArrayOutputStream boasErr = new ByteArrayOutputStream();
      // SystemOutputHijacker.register(new PrintStream(boasOut), new PrintStream(boasErr));
      try {
        Asciidoctor asciidoctor = initWithExtensions(extensions, springRestDocsSnippets != null, format);
        prependConfig.setConfig(config);
        antoraIncludeAdapter.setAntoraDetails(project, antoraModuleDir, fileBaseDir, name);
        // these are shared by all projects, set their details only while holding the lock
        FREEMARKER_INCLUDE_PROCESSOR.setBoundary(templateBoundary);
        // The preprocessor reads all lines up front, which resolves includes before attributes are defined.
        // Therefore activate it only for templates, and leave all other files untouched.
        FREEMARKER_PREPROCESSOR.setFile(isFreemarkerTemplate(file) ? file : null, templateBoundary);
        AntoraReferenceAdapter.setAntoraDetails(project, antoraModuleDir, fileBaseDir, name);
        PreviewBibliography.setPageFile(file);
        asciidoctor.registerLogHandler(logHandler);
        try {
          ProgressIndicator indicator = ProgressManager.getInstance().getProgressIndicator();
          if (indicator == null || !indicator.isCanceled()) {
            Options exportOptions = getExportOptions(getDefaultOptions(format, springRestDocsSnippets, attributes), format);
            if (toDir != null) {
              exportOptions.setToDir(toDir.toAbsolutePath().toString());
            }
            asciidoctor.convertFile(file, exportOptions);
          }
        } finally {
          prependConfig.setConfig("");
          PreviewBibliography.setPageText(null);
          antoraIncludeAdapter.setAntoraDetails(null, null, null, null);
          FREEMARKER_INCLUDE_PROCESSOR.setBoundary(null);
          FREEMARKER_PREPROCESSOR.setFile(null, null);
          asciidoctor.unregisterLogHandler(logHandler);
        }
      } catch (ProcessCanceledException ex) {
        throw ex;
      } catch (Exception | ServiceConfigurationError ex) {
        if (ex instanceof AsciidoctorCoreException ac && (ac.getCause() instanceof IOError io)) {
          ApplicationManager.getApplication().invokeLater(() -> {
            String message = io.getMessage();
            if (message != null) {
              message = message.replaceAll("^" + Pattern.quote("(IOError)"), "");
            }
            new FileAccessProblem(message).show();
          });
        } else {
          LOG.warn("unable to render AsciiDoc document", ex);
          logHandler.log(new LogRecord(Severity.FATAL, ex.getMessage()));
          StringBuilder response = new StringBuilder();
          response.append("unable to render AsciiDoc document");
          Throwable t = ex;
          do {
            response.append("<p>").append(t.getClass().getCanonicalName()).append(": ").append(t.getMessage());
            if (t instanceof MainExitException && t.getMessage().startsWith("unknown encoding name")) {
              response.append("<p>Either your local encoding is not supported by JRuby, or you passed an unrecognized value to the Java property 'file.encoding' either in the IntelliJ options file or via the JAVA_TOOL_OPTION environment variable.");
              String property = SafePropertyAccessor.getProperty("file.encoding", null);
              response.append("<p>encoding passed by system property 'file.encoding': ").append(property);
              response.append("<p>available encodings (excuding aliases): ");
              EncodingDB.getEncodings().forEach(entry -> response.append(entry.getEncoding().getCharsetName()).append(" "));
            }
            t = t.getCause();
          } while (t != null);
          response.append("<p>(the full exception stack trace is available in the IDE's log file. Visit menu item 'Help | Show Log in Explorer' to see the log)");
          boasErr.write(response.toString().getBytes(StandardCharsets.UTF_8));
        }
        return false;
      } finally {
        // SystemOutputHijacker.deregister();
        Notifier notifier = this::notifyAlways;
        notifier.notify(boasOut, boasErr, logHandler.getLogRecords());
      }
    } finally {
      unlock();
    }
    return true;
  }

  private static void lock() {
    int timeout = validateAccess();
    if (timeout == 0) {
      LOCK.lock();
    } else {
      try {
        if (!LOCK.tryLock(timeout, TimeUnit.SECONDS)) {
          LOG.warn("unable to acquire lock after timeout");
          throw new ProcessCanceledException(new RuntimeException("unable to acquire lock after timeout"));
        }
      } catch (InterruptedException e) {
        throw new RuntimeException("unable to acquire lock", e);
      }
    }
  }

  private static void unlock() {
    LOCK.unlock();
  }

  public static Collection<AttributeDeclaration> populateAntoraAttributes(@NotNull Project project, File fileBaseDir, VirtualFile
    antoraModuleDir) {
    Collection<AttributeDeclaration> result = new ArrayList<>();
    if (antoraModuleDir != null) {
      // Antora uses hightlight.js as the default. Making it soft-set so it can be overwritten when needed
      result.add(new AsciiDocAttributeDeclarationDummy("source-highlighter", "highlight.js", true));

      result.addAll(collectAntoraAttributes(antoraModuleDir, project));

      VirtualFile baseDir = LocalFileSystem.getInstance().findFileByIoFile(fileBaseDir);
      if (baseDir == null) {
        baseDir = antoraModuleDir.getFileSystem().findFileByPath(fileBaseDir.getPath());
      }
      VirtualFile antoraPages = findAntoraPagesDir(project, baseDir);
      VirtualFile antoraPartials = findAntoraPartials(project, baseDir);
      String antoraImagesDir = findAntoraImagesDirRelative(project, baseDir);
      String antoraAttachmentsDir = findAntoraAttachmentsDirRelative(project, baseDir);
      VirtualFile antoraExamplesDir = findAntoraExamplesDir(project, baseDir);

      if (antoraPages != null) {
        result.add(new AsciiDocAttributeDeclarationDummy("pagesdir", antoraPages.getCanonicalPath()));
      }
      if (antoraPartials != null) {
        result.add(new AsciiDocAttributeDeclarationDummy("partialsdir", antoraPartials.getCanonicalPath()));
      }
      if (antoraImagesDir != null) {
        result.add(new AsciiDocAttributeDeclarationDummy("imagesdir", antoraImagesDir));
      }
      if (antoraAttachmentsDir != null) {
        result.add(new AsciiDocAttributeDeclarationDummy("attachmentsdir", antoraAttachmentsDir));
      }
      if (antoraExamplesDir != null) {
        result.add(new AsciiDocAttributeDeclarationDummy("examplesdir", antoraExamplesDir.getCanonicalPath()));
      }
    }
    return result;
  }

  public static Collection<AttributeDeclaration> collectAntoraAttributes(VirtualFile antoraModuleDir, Project project) {
    List<AttributeDeclaration> result = new ArrayList<>();
    result.add(new AsciiDocAttributeDeclarationDummy("icons", "font"));
    result.add(new AsciiDocAttributeDeclarationDummy("env-site", ""));
    result.add(new AsciiDocAttributeDeclarationDummy("site-gen", "antora"));
    result.add(new AsciiDocAttributeDeclarationDummy("site-gen-antora", ""));
    result.add(new AsciiDocAttributeDeclarationDummy("page-module", antoraModuleDir.getName()));

    if (antoraModuleDir.getParent() != null && antoraModuleDir.getParent().getParent() != null) {
      VirtualFile antoraFile = antoraModuleDir.getParent().getParent().findChild(ANTORA_YML);
      if (antoraFile != null) {
        AsciiDocProcessUtil.runInReadActionWithWriteActionPriority(() -> {
          for (VirtualFile playbook : AsciiDocAntoraPlaybookIndex.getVirtualFiles(project)) {
            result.addAll(getAntoraPlaybookAsciiDocAttributes(project, playbook));
          }

          result.addAll(getAntoraComponentDescriptorAsciiDocAttributes(project, antoraFile));
        });
      }
    }
    return result;
  }

  private static final Key<CachedValue<List<AttributeDeclaration>>> KEY_ASCIIDOC_ATTRIBUTES = new Key<>("asciidoc-attributes-in-yaml");
  private static final Key<CachedValue<Map<String, Object>>> KEY_ASCIIDOC_YAML_ATTRIBUTES = new Key<>("asciidoc-antora-yaml");

  public static List<AttributeDeclaration> getAntoraPlaybookAsciiDocAttributes(Project project, VirtualFile antoraFile) {
    if (!antoraFile.isValid()) {
      return Collections.emptyList();
    }
    PsiFile currentFile = PsiManager.getInstance(project).findFile(antoraFile);
    if (currentFile == null) {
      return Collections.emptyList();
    }
    return CachedValuesManager.getCachedValue(currentFile, KEY_ASCIIDOC_ATTRIBUTES,
      () -> {
        List<AttributeDeclaration> result = new ArrayList<>();
        Object reference = currentFile;
        try {
          Map<String, Object> antora;
          antora = AsciiDocWrapper.readAntoraYaml(project, antoraFile);
          Object asciidoc = antora.get("asciidoc");
          if (asciidoc instanceof Map<?, ?> asciidocMap) {
            Object attributes = asciidocMap.get("attributes");
            if (attributes instanceof Map) {
              @SuppressWarnings("unchecked") Map<Object, Object> map = (Map<Object, Object>) attributes;
              map.forEach((k, v) -> {
                String vs;
                boolean soft = false;
                if (v == null) {
                  vs = null;
                  soft = false;
                } else if (v instanceof Boolean b && !b) {
                  // false -> soft unset
                  vs = null;
                  soft = true;
                } else {
                  vs = v.toString();
                }
                result.add(new AsciiDocAttributeDeclarationDummy(k.toString(), vs, soft));
              });
            }
            if (antora.get("ext") != null) {
              // extensions like the collector make this more difficult, therefore don't look only at this single file
              reference = PsiModificationTracker.MODIFICATION_COUNT;
            }
          }
        } catch (YAMLException ignored) {
          // continue without detailed Antora information
        }
        return CachedValueProvider.Result.create(result, reference);
      }
    );
  }

  public static List<AttributeDeclaration> getAntoraComponentDescriptorAsciiDocAttributes(Project project, VirtualFile antoraFile) {
    if (!antoraFile.isValid()) {
      return Collections.emptyList();
    }
    PsiFile currentFile = PsiManager.getInstance(project).findFile(antoraFile);
    if (currentFile == null) {
      return Collections.emptyList();
    }
    return CachedValuesManager.getCachedValue(currentFile, KEY_ASCIIDOC_ATTRIBUTES,
      () -> {
        List<AttributeDeclaration> result = new ArrayList<>();
        Object reference = currentFile;
        try {
          Map<String, Object> antora = readAntoraYaml(project, antoraFile);
          mapAttribute(result, antora, "name", "page-component-name");
          mapAttribute(result, antora, "version", "page-component-version");
          mapAttribute(result, antora, "title", "page-component-title");
          mapAttribute(result, antora, "version", "page-version");
          mapAttribute(result, antora, "display-version", "page-display-version");
          Object asciidoc = antora.get("asciidoc");
          if (asciidoc instanceof Map<?, ?> asciidocMap) {
            Object attributes = asciidocMap.get("attributes");
            if (attributes instanceof Map) {
              @SuppressWarnings("unchecked") Map<Object, Object> map = (Map<Object, Object>) attributes;
              map.forEach((k, v) -> {
                String vs;
                boolean soft = false;
                if (v == null) {
                  vs = null;
                  soft = false;
                } else if (v instanceof Boolean b && !b) {
                  // false -> soft unset
                  vs = null;
                  soft = true;
                } else {
                  vs = v.toString();
                }
                result.add(new AsciiDocAttributeDeclarationDummy(k.toString(), vs, soft));
              });
            }
          }
          if (antora.get("ext") != null) {
            // extensions like the collector make this more difficult, therefore don't look only at this single file
            reference = PsiModificationTracker.MODIFICATION_COUNT;
          }
        } catch (YAMLException ignored) {
          // continue without detailed Antora information
        }
        return CachedValueProvider.Result.create(result, reference);
      }
    );
  }

  public static @NotNull Map<String, Object> readAntoraYaml(Project project, VirtualFile antoraFile) {
    if (!antoraFile.isValid()) {
      return new HashMap<>();
    }
    PsiFile currentFile = PsiManager.getInstance(project).findFile(antoraFile);
    if (currentFile == null) {
      throw new YAMLException("File not found: " + antoraFile.getPath());
    }
    Map<String, Object> componentDescriptor = CachedValuesManager.getCachedValue(currentFile, KEY_ASCIIDOC_YAML_ATTRIBUTES,
      () -> {
        Map<String, Object> result;
        Yaml yaml = new Yaml();
        Object r = yaml.load(currentFile.getText());
        if (!(r instanceof Map)) {
          // result will be null if file is empty
          result = new HashMap<>();
        } else {
          //noinspection unchecked
          result = (Map<String, Object>) r;
        }
        // starting from Antora 3.0.0.alpha-3 a version can be empty. It will be treated internally as an empty string
        result.putIfAbsent("version", "");
        result = Collections.unmodifiableMap(result);
        return CachedValueProvider.Result.create(result, currentFile);
      });

    if (antoraFile.getName().equals("antora.yml")) {
      // clone the map to avoid polluting the cache
      Object ext = componentDescriptor.get("ext");
      if (ext instanceof Map<?, ?> extMap) {
        Object collector = extMap.get("collector");
        if (collector != null) {
          // clone the component descriptor to avoid modifying the original
          componentDescriptor = new HashMap<>(componentDescriptor);
          if (collector instanceof List<?> collectors) {
            for (Object item : collectors) {
              if (item instanceof Map<?, ?> itemMap) {
                parseCollectorScan(project, antoraFile.getParent(), componentDescriptor, itemMap);
              }
            }
          } else if (collector instanceof Map<?, ?> collectorMap) {
            parseCollectorScan(project, antoraFile.getParent(), componentDescriptor, collectorMap);
          }
          componentDescriptor = Collections.unmodifiableMap(componentDescriptor);
        }
      }
    }
    return componentDescriptor;
  }

  /**
   * Overwrite all Antora component descriptor properties with those found in generated <code>antora.yml</code> component descriptor.
   * If it doesn't exist, do nothing.
   */
  private static void parseCollectorScan(Project project, VirtualFile parent, Map<String, Object> combined, Map<?, ?> item) {
    if (!(item.get("scan") instanceof Map)) {
      return;
    }
    item = (Map<?, ?>) item.get("scan");
    if (item.get("basedir") != null) {
      return;
    }
    if (!(item.get("dir") instanceof String)) {
      return;
    }
    String dir = (String) item.get("dir");
    parent = parent.findFileByRelativePath(dir);
    if (parent == null) {
      return;
    }
    VirtualFile generatedAntoraFile = parent.findChild("antora.yml");
    if (generatedAntoraFile == null) {
      return;
    }
    PsiFile currentFile = PsiManager.getInstance(project).findFile(generatedAntoraFile);
    if (currentFile == null) {
      return;
    }

    Map<String, Object> componentDescriptor = CachedValuesManager.getCachedValue(currentFile, KEY_ASCIIDOC_YAML_ATTRIBUTES,
      () -> {
        Map<String, Object> result;
        Yaml yaml = new Yaml();
        Object r = yaml.load(currentFile.getText());
        if (!(r instanceof Map)) {
          // result will be null if file is empty
          result = new HashMap<>();
        } else {
          //noinspection unchecked
          result = (Map<String, Object>) r;
        }
        result = Collections.unmodifiableMap(result);
        return CachedValueProvider.Result.create(result, currentFile);
      });

    combined.putAll(componentDescriptor);
    if (componentDescriptor.get("prerelease") == null) {
      combined.remove("prerelease");
    }
  }

  public Options getExportOptions(Options options, FileType fileType) {
    if (fileType == FileType.HTML || fileType == FileType.BROWSER || fileType == FileType.DOCX) {
      options.setOption(Options.STANDALONE, true);
    }
    return options;
  }

  private static final Pattern ATTRIBUTE_REFERENCE = Pattern.compile("(?<!\\\\)\\{([\\w][\\w-]*)}");
  private static final int MAX_ATTRIBUTE_NESTING = 10;

  /**
   * Attributes passed via the API are not expanded by Asciidoctor, therefore expand references to other attributes
   * like for example in the attributes of an <code>antora.yml</code> (#2142).
   * Unknown references are left unchanged.
   */
  static String resolveAttributeReferences(String value, Map<String, String> values, int depth) {
    if (depth >= MAX_ATTRIBUTE_NESTING || value.indexOf('{') == -1) {
      return value;
    }
    Matcher matcher = ATTRIBUTE_REFERENCE.matcher(value);
    StringBuilder result = new StringBuilder();
    while (matcher.find()) {
      String replacement = values.get(matcher.group(1).toLowerCase(Locale.ROOT));
      if (replacement == null) {
        replacement = matcher.group();
      } else {
        replacement = resolveAttributeReferences(replacement, values, depth + 1);
      }
      matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
    }
    matcher.appendTail(result);
    return result.toString();
  }

  @SuppressWarnings("checkstyle:ParameterNumber")
  private Options getDefaultOptions(FileType fileType, VirtualFile
    springRestDocsSnippets, Collection<AttributeDeclaration> attributes) {
    AttributesBuilder builder = Attributes.builder()
      .showTitle(true)
      .backend(fileType.backend)
      .sourceHighlighter("coderay@")
      .attribute("coderay-css@", "style")
      .attribute("env", "idea")
      .attribute("skip-front-matter@")
      .attribute("env-idea");

    if (fileType == FileType.JCEF || fileType == FileType.BROWSER) {
      // 'tabs-sync-option' ensures that the preview keeps the state of the tabs when editing
      builder.attribute("tabs-sync-option");
    }

    if (springRestDocsSnippets != null) {
      builder.attribute("snippets", springRestDocsSnippets.getCanonicalPath());
    }

    Map<String, String> attributeValues = new HashMap<>();
    for (AttributeDeclaration entry : attributes) {
      if (entry.getAttributeValue() != null) {
        attributeValues.put(entry.getAttributeName().toLowerCase(Locale.ROOT), entry.getAttributeValue());
      }
    }
    for (AttributeDeclaration entry : attributes) {
      if (entry.getAttributeValue() != null) {
        builder.attribute(entry.getAttributeName(), resolveAttributeReferences(entry.getAttributeValue(), attributeValues, 0) + (entry.isSoft() ? "@" : ""));
      } else {
        builder.attribute("!" + entry.getAttributeName(), entry.isSoft() ? "@" : "");
      }
    }

    String graphvizDot = System.getenv("GRAPHVIZ_DOT");
    if (graphvizDot != null) {
      builder.attribute("graphvizdot@", graphvizDot);
    }

    Attributes attrs = builder.build();

    final AsciiDocApplicationSettings settings = AsciiDocApplicationSettings.getInstance();
    if ((fileType == FileType.HTML || fileType == FileType.DOCX) && fileBaseDir != null) {
      // relative paths like imagesoutdir would otherwise be resolved against the working directory of the IDE (#1968)
      attrs.setAttribute("outdir", fileBaseDir.getAbsolutePath());
    }
    if (imagesPath != null) {
      if (fileType == FileType.JAVAFX || fileType == FileType.JCEF || fileType == FileType.BROWSER || fileType == FileType.PDF) {
        if (settings.getAsciiDocPreviewSettings().getHtmlPanelProviderInfo().getClassName().equals(AsciiDocJCEFHtmlPanelProvider.class.getName()) || fileType == FileType.BROWSER) {
          // will only work in UNSAFE mode as Asciidoctor will otherwise report path is outside of jail; recovering automatically
          if (settings.getAsciiDocPreviewSettings().getSafeMode(project) == SafeMode.UNSAFE) {
            attrs.setAttribute("outdir", imagesPath.toAbsolutePath().normalize().toString());
            // this prevents asciidoctor diagram to render images to a folder {outdir}/{imagesdir} ...
            // ... that might then be outside of the temporary folder as {imagesdir} might traverse to a parent folder
            // beware that the HTML output will still prepends {imagesdir} that later needs to be removed from HTML output
            // https://github.com/asciidoctor/asciidoctor-diagram/issues/110
            attrs.setAttribute("imagesoutdir", imagesPath.toAbsolutePath().normalize().toString());
          } else {
            attrs.setAttribute("cachedir", new File(fileBaseDir, ".asciidoctor/diagram").getAbsolutePath());
            attrs.setAttribute("imagesoutdir", new File(fileBaseDir, ".asciidoctor/images").getAbsolutePath());
          }
        }
      } else {
        attrs.setAttribute("diagram-nocache-option", "");
      }
    }

    if (settings.getAsciiDocPreviewSettings().isKrokiEnabled()) {
      if (settings.getAsciiDocPreviewSettings().getSafeMode(project) == SafeMode.UNSAFE) {
        // when rendering PDFs with Kroki, or when embedding diagrams in HTML the attribute 'allow-uri-read' needs to be set
        attrs.setAttribute("allow-uri-read", "");
      }
      String krokiUrl = settings.getAsciiDocPreviewSettings().getKrokiUrl();
      if (!StringUtils.isEmpty(krokiUrl)) {
        attrs.setAttribute("kroki-server-url", krokiUrl);
      }
      if (fileType == FileType.JAVAFX || fileType == FileType.JEDITOR) {
        attrs.setAttribute("kroki-default-format", "png");
      }
      if (fileType == FileType.PDF && settings.getAsciiDocPreviewSettings().getSafeMode(project) != SafeMode.SECURE) {
        // fetch diagrams while converting, so that a failure is reported instead of an unusable remote image in the PDF
        attrs.setAttribute("kroki-fetch-diagram", "");
      }
    }

    settings.getAsciiDocPreviewSettings().getAttributes().forEach(attrs::setAttribute);

    OptionsBuilder opts = Options.builder().safe(settings.getSafe(project)).backend(fileType.backend).standalone(false)
      .attributes(attrs)
      .option("sourcemap", "true");

    if (fileBaseDir != null && fileBaseDir.exists()) {
      opts = opts.baseDir(fileBaseDir);
    }

    return opts.build();
  }

  public Map<String, String> getAttributes() {
    if (attributesRetriever == null) {
      // might have failed if Asciidoctor initialization has failed
      return Collections.emptyMap();
    }
    return attributesRetriever.getAttributes();
  }

  public enum FileType {
    PDF("pdf"),
    HTML("html5"),
    BROWSER("html5"),
    JAVAFX("html5"),
    JCEF("html5"),
    DOCX("docbook5"),
    JEDITOR("html5");

    private final String backend;

    FileType(String backend) {
      this.backend = backend;
    }

    @Override
    public String toString() {
      return backend;
    }

  }

  private static void mapAttribute(Collection<AttributeDeclaration> result, Map<String, Object> antora, String
    nameSource, String nameTarget) {
    Object value = antora.get(nameSource);
    if (value != null) {
      result.add(new AsciiDocAttributeDeclarationDummy(nameTarget, value.toString()));
    }
  }

  @NotNull
  public static String enrichPage(@NotNull String html, String
    standardCss, String mermaidScript, String asciidoctorTabsScript, @NotNull Map<String, String> attributes, @Nullable Project project) {

    html = enrichPageMaxWidth(html, attributes);

    html = enrichPageDocTypeAndBodyClass(html, attributes);

    /* Add CSS line; if styles can't be loaded, use default styles. */
    String stylesheet = attributes.get("stylesheet");
    if (stylesheet != null && stylesheet.length() != 0) {
      String linkcss = attributes.get("linkcss");
      String stylesdir = attributes.get("stylesdir");
      if (linkcss != null) {
        String css = stylesheet;
        // stylesdir default value is ".", therefore ignore it
        if (stylesdir != null && !stylesdir.equals(".")) {
          css = stylesdir + "/" + stylesheet;
        }
        // Load remote stylesheet. Only if that succeeds, remove the standard stylesheet with JavaScript
        // a background color as a background color is necessary for OSR JCEF preview
        // https://github.com/asciidoctor/asciidoctor-intellij-plugin/issues/954
        html = html
          .replace("<head>", "<head>" +
            "<style>body { background-color: rgb(255, 255, 255); }</style>" +
            "<link rel='stylesheet' type='text/css' href='" + css + "' onload=\"document.head.querySelectorAll('[data-default]').forEach(e => e.remove())\" onerror=\"var node = document.getElementById('mathjaxerrortext'); var text = document.createTextNode('Unable to load custom stylesheet, check if URL is valid and accessible: ' + this.href); node.parentNode.insertBefore(text, node) \" />" +
            standardCss);
      } else {
        // custom stylesheet set
        VirtualFile stylesdirVf = LocalFileSystem.getInstance().findFileByPath(attributes.get("docdir"));
        if (stylesdirVf != null) {
          String css;
          if (stylesdir != null && stylesdir.length() != 0) {
            File stylesdirFile = new File(stylesdir);
            if (!stylesdirFile.isAbsolute()) {
              stylesdirVf = stylesdirVf.findFileByRelativePath(stylesdir);
            } else {
              stylesdirVf = LocalFileSystem.getInstance().findFileByIoFile(stylesdirFile);
            }
          }
          if (stylesdirVf == null) {
            css = "/* unable to find CSS at '" + stylesdir + "' */" + standardCss;
          } else {
            VirtualFile stylesheetVf = stylesdirVf.findFileByRelativePath(stylesheet);
            if (stylesheetVf != null) {
              try (InputStream is = stylesheetVf.getInputStream()) {
                css = IOUtils.toString(is, StandardCharsets.UTF_8);
              } catch (IOException ex) {
                css = "/* unable to read CSS from " + stylesdirVf.getCanonicalPath() + ": " + ex.getMessage() + " */ " + standardCss;
              }
            } else {
              css = "/* unable to find stylesheet '" + stylesheet + "' */ " + standardCss;
            }
          }
          // add a background color as a background color is necessary for OSR JCEF preview
          // https://github.com/asciidoctor/asciidoctor-intellij-plugin/issues/954
          html = html
            .replace("<head>", "<head>" + "<style>body { background-color: rgb(255, 255, 255); }</style><style>" + css + "</style>");
        }
      }
    } else {
      // use standard stylesheet
      if (standardCss != null) {
        html = html
          .replace("<head>", "<head>" + standardCss);
      }
    }

    html = enrichPageHighlightJs(html, attributes, project);

    String docinfo = attributes.get("docinfo");
    if (docinfo != null && docinfo.length() != 0) {
      // custom stylesheet set
      String docinfodir = attributes.get("docinfodir");
      VirtualFile docinfodirVf = LocalFileSystem.getInstance().findFileByPath(attributes.get("docdir"));
      if (docinfodirVf != null) {
        if (docinfodir != null && docinfodir.length() != 0) {
          File docinfodirFile = new File(docinfodir);
          if (!docinfodirFile.isAbsolute()) {
            docinfodirVf = docinfodirVf.findFileByRelativePath(docinfodir);
          } else {
            docinfodirVf = LocalFileSystem.getInstance().findFileByIoFile(docinfodirFile);
          }
        }
        if (docinfodirVf != null) {
          StringTokenizer st = new StringTokenizer(docinfo, ",");
          while (st.hasMoreTokens()) {
            String token = st.nextToken().trim();
            if (token.equals("shared") || token.equals("shared-head") || token.equals("private") || token.equals("private-head")) {
              String prefix = "";
              if (token.startsWith("private")) {
                prefix = attributes.get("docname") + "-";
              }
              VirtualFile file = docinfodirVf.findChild(prefix + "docinfo.html");
              if (file != null) {
                String content;
                try (InputStream is = file.getInputStream()) {
                  content = IOUtils.toString(is, StandardCharsets.UTF_8);
                } catch (IOException ex) {
                  content = "<!-- unable to read contents from " + file.getCanonicalPath() + ": " + ex.getMessage() + " -->";
                }
                content = replaceAttributes(content, attributes);
                html = html
                  .replace("</head>", content + "</head>");
              }
            }
            if (token.equals("shared") || token.equals("shared-footer") || token.equals("private") || token.equals("private-footer")) {
              String prefix = "";
              if (token.startsWith("private")) {
                prefix = attributes.get("docname") + "-";
              }
              VirtualFile file = docinfodirVf.findChild(prefix + "docinfo-footer.html");
              if (file != null) {
                String content;
                try (InputStream is = file.getInputStream()) {
                  content = IOUtils.toString(is, StandardCharsets.UTF_8);
                } catch (IOException ex) {
                  content = "<!-- unable to read contents from " + file.getCanonicalPath() + ": " + ex.getMessage() + " -->";
                }
                content = replaceAttributes(content, attributes);
                html = html
                  .replace("</body>", content + "</body>");
              }
            }
          }
        }
      }
    }

    AsciiDocApplicationSettings asciiDocApplicationSettings = AsciiDocApplicationSettings.getInstance();
    if (mermaidScript != null && html.contains("<pre class=\"mermaid\">") && asciiDocApplicationSettings.getAsciiDocPreviewSettings().isEnableBuiltInMermaid()) {
      html = html.replaceAll("</body>", mermaidScript + "</body>");
    }
    if (asciidoctorTabsScript != null && html.contains("<div class=\"ulist tablist\">")) {
      html = html.replaceAll("</body>", asciidoctorTabsScript + "</body>");
    }

    return html;
  }

  private static String enrichPageDocTypeAndBodyClass(String html, @NotNull Map<String, String> attributes) {
    /* Add body classes */
    String doctype = attributes.get("doctype");
    String bodyClass = "";
    if (doctype != null && doctype.length() != 0) {
      bodyClass += doctype + " ";
    }

    String tocClass = attributes.get("toc-class");
    String toc = attributes.get("toc");
    if (tocClass != null && toc != null) {
      bodyClass += tocClass + " ";
      String tocPosition = attributes.get("toc-position");
      if (tocPosition != null && tocPosition.length() != 0) {
        bodyClass += "toc-" + tocPosition + " ";
      }
      if (tocClass.length() > 0) {
        // in embedded mode, the class of the toc is always set to 'toc'
        // this way it will not be placed left or right using the standard CSS
        // this replacement fixes it by setting it to the real 'toc-class'
        html = html.replaceAll("<div id=\"toc\" class=\"toc\">", "<div id=\"toc\" class=\"" + tocClass + "\">\n");
      }
    }

    if (bodyClass.length() > 0) {
      html = html
        .replace("<body>", "<body class='" + bodyClass + "' />");
    }
    return html;
  }

  private static String enrichPageMaxWidth(@NotNull String html, @NotNull Map<String, String> attributes) {
    /* Add max-width classes */
    String maxWidth = attributes.get("max-width");
    if (maxWidth != null) {
      html = html.replaceAll("(<div id=\"(content|footnotes)\")", "$1 " + Matcher.quoteReplacement("style=\"max-width: " + maxWidth + "\")"));
    }
    return html;
  }

  static String enrichPageHighlightJs(@NotNull String html, @NotNull Map<String, String> attributes, @Nullable Project project) {
    /* Add HighlightJS line */
    if (Objects.equals(attributes.get("source-highlighter"), "highlightjs") || // will work both with and without a dot
      Objects.equals(attributes.get("source-highlighter"), "highlight.js")) {
      String theme = attributes.get("highlightjs-theme");
      if (theme == null) {
        theme = "github";
      }
      String dir = attributes.get("highlightjsdir");
      String css;
      StringBuilder js;
      if (dir == null) {
        css = PreviewStaticServer.getScriptUrl("highlightjs/styles/" + theme + ".min.css");
        js = new StringBuilder("<script src='" + PreviewStaticServer.getScriptUrl("highlightjs/highlight.min.js") + "'></script>");
      } else {
        if (dir.matches("^https?://.*")) {
          css = dir + "/styles/" + theme + ".min.css";
          js = new StringBuilder("<script src='" + dir + "/highlight.min.js" + "'></script>");
          String langs = attributes.get("highlightjs-languages");
          if (langs != null) {
            for (String lang : langs.split(",", -1)) {
              js.append("<script src='").append(dir).append("/languages/").append(lang.trim()).append(".min.js'></script>");
            }
          }
        } else {
          if (dir.startsWith("file:")) {
            // a "file:" URL is an absolute location; convert it to a path so it is checked against the project roots below
            dir = URLDecoder.decode(dir.substring("file:".length()), StandardCharsets.UTF_8).replace('\\', '/');
            if (dir.startsWith("///")) {
              dir = dir.substring(2);
            }
          }
          // if not an absolute path on linux or windows, prefix project root
          if (!dir.startsWith("/") && dir.indexOf(':') != 1) {
            String docfile = attributes.get("docfile");
            if (Platform.IS_WINDOWS && docfile != null) {
              docfile = docfile.replaceAll("\\\\", "/");
            }
            if (docfile != null && project != null) {
              // a relative path is only allowed below the project root that contains the document;
              // otherwise (for example a document outside the project) it must not be served
              boolean found = false;
              for (VirtualFile root : AsciiDocUtil.getRoots(project)) {
                if (docfile.startsWith(root.getPath())) {
                  dir = root.getPath() + "/" + dir;
                  found = true;
                  break;
                }
              }
              if (!found) {
                dir = ""; // not allowed scenario, for example a document outside the project
              }
            } else {
              dir = ""; // not allowed scenario
            }
          } else {
            if (project != null) {
              boolean found = false;
              for (VirtualFile root : AsciiDocUtil.getRoots(project)) {
                if (dir.startsWith(root.getPath())) {
                  found = true;
                  break;
                }
              }
              if (!found) {
                dir = ""; // not allowed scenario
              }
            }
          }
          js = new StringBuilder("<script src='" + PreviewStaticServer.signFile(dir + "/highlight.min.js") + "'></script>");
          String langs = attributes.get("highlightjs-languages");
          if (langs != null) {
            for (String lang : langs.split(",", -1)) {
              js.append("<script src='").append(PreviewStaticServer.signFile(dir + "/languages/" + lang.trim() + ".min.js")).append("'></script>");
            }
          }
          css = PreviewStaticServer.signFile(dir + "/styles/" + theme + ".min.css");
        }
      }
      // add styleheet at the end of the header to avoid interfering with the mechanism to unload the standard stylesheet once the custom stylesheet has been loaded
      // language=JavaScript
      html = html
          .replace("</head>", "<link rel='stylesheet' data-default type='text/css' href='" + css + "' />" + "</head>");
      // language=JavaScript
      html = html.replace("</body>", js + "</body>");
      // language=JavaScript
      html = html.replace("</body>", """
        <script>
        if (!hljs.initHighlighting.called) {
          hljs.initHighlighting.called = true;
          [].slice.call(document.querySelectorAll('pre.highlight > code')).forEach(function (el) { hljs.highlightElement(el) })
        }
        </script></body>""");
    }
    return html;
  }

  private static String replaceAttributes(String template, Map<String, String> attributes) {
    Matcher matcher = ATTRIBUTES.matcher(template);
    Map<String, AtomicInteger> recursionProtection = new HashMap<>();
    while (matcher.find()) {
      String attributeName = matcher.group(1);
      String attributeValue = attributes.get(attributeName);
      if (attributeValue != null) {
        AtomicInteger recursionCounter = recursionProtection.computeIfAbsent(attributeName, s -> new AtomicInteger(0));
        if (recursionCounter.intValue() > 20 || recursionProtection.size() > 100) {
          return template;
        }
        recursionCounter.incrementAndGet();
        template = new StringBuilder(template).replace(matcher.start(), matcher.end(), attributeValue).toString();
        matcher = ATTRIBUTES.matcher(template);
      }
    }
    return template;
  }

}
