import path from "path";
import chalk from "chalk";
import { args } from "../arguments";
import { Script } from "../common";
import { Directory, File, Helper, Logger } from "@commonSrc/serverOrElectron";

const logger = new Logger("app-prebuild");

const script = new Script();

const packageName = script.appConfig.android?.package;
if (!packageName) throw new Error("Package name not found in app config");

const INTENTS_TO_ADD = `    
    <intent-filter>
      <action android:name="android.intent.action.VIEW" />
      <category android:name="android.intent.category.DEFAULT" />
      <category android:name="android.intent.category.BROWSABLE" />

      <data android:mimeType="application/pdf" android:scheme="content" />
      <data android:mimeType="application/pdf" android:scheme="file" />
    </intent-filter>
`;

const UTILITIES_SCHEME_INTENT_FILTER = `    <intent-filter>
      <action android:name="android.intent.action.VIEW" />
      <category android:name="android.intent.category.DEFAULT" />
      <category android:name="android.intent.category.BROWSABLE" />
      <data android:scheme="utilities" />
    </intent-filter>`;

const getPath = async (relativePath: string) => {
  const pathLocal = path.resolve(script.PATHS.app, relativePath);
  if (!(await new File(pathLocal).exists())) {
    logger.log(
      chalk.yellow(
        `Creating directory: ${pathLocal} with relative path: ${relativePath}`,
      ),
    );
    if (!args.ARGS.testing) {
      await new Directory(pathLocal).mkdir({ recursive: true });
    }
  }

  return pathLocal;
};

script.addStep("Remove android directory", async () => {
  const android = new Directory(path.join(script.PATHS.app, "android"));

  if (!args.ARGS.testing) await android.rm({ recursive: true, force: true });
  else
    logger.log(
      chalk.yellow("Testing mode: Skipping android directory removal"),
    );
});

script.addStep("Verify google-services.json", async () => {
  const googleServicesJson = new File(
    path.join(script.PATHS.app, "google-services.json"),
  );
  if (args.ARGS.testing) {
    logger.log(
      chalk.yellow("Testing mode: Skipping google-services.json verification"),
    );
    return;
  }

  if (await googleServicesJson.exists()) return;

  if (typeof process.env.GOOGLE_SERVICES_JSON !== "string")
    throw new Error("Missing google-services.json file");

  await googleServicesJson.writeFile(
    Buffer.from(process.env.GOOGLE_SERVICES_JSON, "base64"),
  );
});

script.addStep("Run yarn expo prebuild", async () => {
  if (!args.ARGS.testing) {
    const exec = new script.Exec();

    exec.async.onData((chunk) => {
      logger.log("[Prebuild]:", chunk);
    });

    await exec.async.run("yarn expo prebuild --platform android --clean", {
      cwd: script.PATHS.app,
      env: {
        ...process.env,
        PLATFORM: "android",
        BUILD_PROFILE: process.env.BUILD_PROFILE || "production",
      },
      signal: script.signal,
    });

    const android = new Directory(path.join(script.PATHS.app, "android"));
    if (!(await android.exists()))
      throw new Error("Android directory not found");
  } else {
    logger.log(chalk.yellow("Testing mode: Skipping yarn expo prebuild"));
  }
});

type NativeModuleEntry = {
  name?: string;
  initPath: string;
  finalPath: string;
  service?: string;
  exceptions?: string[];
};

const TEXT_EXTENSIONS = new Set([".kt", ".java", ".xml", ".txt", ".json"]);

const isExceptionMatch = (
  entryName: string,
  relativePath: string,
  exceptions: Set<string>,
): boolean => {
  if (exceptions.size === 0) return false;
  const normalizedRel = relativePath.replace(/\\/g, "/");
  return exceptions.has(entryName) || exceptions.has(normalizedRel);
};

const collectRelativeFiles = async (
  baseDir: string,
  exceptions: Set<string>,
  currentRelDir = "",
): Promise<string[]> => {
  const targetDir = currentRelDir
    ? path.resolve(baseDir, currentRelDir)
    : baseDir;
  const entries = await new Directory(targetDir).readDir();
  const collected: string[] = [];

  for (const entryName of entries) {
    const relPath = currentRelDir
      ? path.posix.join(currentRelDir, entryName)
      : entryName;
    if (isExceptionMatch(entryName, relPath, exceptions)) continue;

    const absPath = path.resolve(baseDir, relPath);
    const stats = await new File(absPath).stats();
    if (stats && stats.isDirectory()) {
      const nested = await collectRelativeFiles(baseDir, exceptions, relPath);
      collected.push(...nested);
    } else {
      collected.push(relPath);
    }
  }

  return collected;
};

const resolveJavaSubPackageSegments = (
  initPath: string,
  relPath: string,
): string[] => {
  const baseSubFolder = initPath
    .replace(/\\/g, "/")
    .replace(/^\/?native\/?/, "")
    .replace(/\/+$/, "");
  const relDir = path.posix.dirname(relPath.replace(/\\/g, "/"));
  const rawSegments = [
    ...(baseSubFolder ? baseSubFolder.split("/") : []),
    ...(relDir === "." ? [] : relDir.split("/")),
  ];
  return rawSegments.filter(Boolean).map((segment) => segment.toLowerCase());
};

script.addStep("Create modules", async () => {
  const { default: modules } =
    (await import("@appSrc/native/modules.json")) as {
      default: NativeModuleEntry[];
    };

  const packagePath = packageName.replace(/\./g, "/");

  await Helper.Arrays.forEachQueue(3, modules, async (module) => {
    const modulePath = await getPath(module.initPath);
    const exceptions = new Set(module.exceptions ?? []);
    const isJavaRoot = /(?:^|\/)java\/?$/.test(
      module.finalPath.replace(/\\/g, "/"),
    );

    let files: string[];

    if (!module.name) {
      files = await collectRelativeFiles(modulePath, exceptions);
      if (files.length === 0) {
        logger.warn(
          chalk.yellow(
            `No files found in ${modulePath} for module with initPath: ${module.initPath}`,
          ),
        );
        return;
      }
    } else {
      if (isExceptionMatch(module.name, module.name, exceptions)) {
        return;
      }
      files = [module.name];
    }

    if (!files) return;

    const finalBasePath = await getPath(module.finalPath);

    await Helper.Arrays.forEachQueue(3, files, async (relPath) => {
      const file = new File(path.resolve(modulePath, relPath));
      if (!(await file.exists()))
        throw new Error(`Module file not found: ${relPath} in ${modulePath}`);

      const destPath = isJavaRoot
        ? path.resolve(
            finalBasePath,
            packagePath,
            ...resolveJavaSubPackageSegments(module.initPath, relPath),
            path.basename(relPath),
          )
        : path.resolve(finalBasePath, relPath);

      const destFile = new File(destPath);
      await destFile.mkdir({ recursive: true });

      if (!args.ARGS.testing) {
        const ext = path.extname(relPath).toLowerCase();
        if (TEXT_EXTENSIONS.has(ext)) {
          const content = await file
            .readFile("utf8")
            .then((c) => c.replace(/com\.package\.name/g, packageName));

          await destFile.writeFile(content, "utf8");
        } else {
          await file.copyFile(destFile.path);
        }
      } else {
        logger.log(
          chalk.yellow(`Testing mode: Skipping module write for ${relPath}`),
        );
      }
    });
  });
});

script.addStep("Add intents to AndroidManifest", async () => {
  const androidManifestPath = path.resolve(
    script.PATHS.app,
    "android",
    "app",
    "src",
    "main",
    "AndroidManifest.xml",
  );

  const manifest = new File(androidManifestPath);
  let manifestContent = await manifest.readFile("utf8");

  const activity = manifestContent
    .match(/<activity[\s\S]*<\/activity>/g)
    ?.find((act) => act.includes("MainActivity"));
  if (!activity)
    throw new Error("MainActivity not found in AndroidManifest.xml");

  const intentParts: string[] = [];
  if (!activity.includes('android:mimeType="application/pdf"')) {
    intentParts.push(INTENTS_TO_ADD);
  }
  if (!activity.includes('android:scheme="utilities"')) {
    intentParts.push(`${UTILITIES_SCHEME_INTENT_FILTER}\n`);
  }
  const intentsBlock = intentParts.join("");

  if (intentsBlock) {
    manifestContent = manifestContent.replace(
      activity,
      activity.replace("</activity>", `${intentsBlock}</activity>`),
    );
  }

  if (args.ARGS.testing) {
    logger.log(
      chalk.yellow(
        "Testing mode: Skipping AndroidManifest.xml permissions write",
      ),
    );
    return;
  }

  await manifest.writeFile(manifestContent);
});

script.addStep("Modify AndroidManifest", async () => {
  const { default: modules } = await import("@appSrc/native/modules.json");
  const services = modules.map((m) => m.service || "").filter(Boolean);

  const androidManifestPath = path.resolve(
    script.PATHS.app,
    "android",
    "app",
    "src",
    "main",
    "AndroidManifest.xml",
  );

  const manifest = new File(androidManifestPath);

  const manifestContent = await manifest.readFile("utf8");
  const application = manifestContent.match(
    /<application.*<\/application>/s,
  )?.[0];

  if (!application) {
    throw new Error("No <application> tag found in AndroidManifest.xml");
  }

  const missingServices = services.filter((snippet) => {
    const nameMatch = snippet.match(/android:name="([^"]+)"/);
    if (!nameMatch) return !application.includes(snippet.trim());
    return !application.includes(`android:name="${nameMatch[1]}"`);
  });

  const newApplication =
    missingServices.length > 0
      ? application.replace(
          "</application>",
          [...missingServices, "</application>"].join("\n"),
        )
      : application;

  let updatedManifest = manifestContent.replace(application, newApplication);

  const queriesMatch = updatedManifest.match(/<queries>([\s\S]*?)<\/queries>/);
  if (queriesMatch && !queriesMatch[1].includes("VIEW_DOWNLOADS")) {
    const additionalQueries = `    <intent>
      <action android:name="android.intent.action.VIEW_DOWNLOADS" />
    </intent>
    <intent>
      <action android:name="android.intent.action.VIEW" />
      <data android:mimeType="*/*" />
    </intent>`;
    updatedManifest = updatedManifest.replace(
      "</queries>",
      `${additionalQueries}\n  </queries>`,
    );
  }

  if (args.ARGS.testing) {
    logger.log(
      chalk.yellow("Testing mode: Skipping AndroidManifest.xml modification"),
    );
  } else {
    await manifest.writeFile(updatedManifest);
  }
});

script.addStep("Edit MainApplication", async () => {
  const mainApplicationPath = await getPath(
    `android/app/src/main/java/${packageName.replace(
      /\./g,
      "/",
    )}/MainApplication.kt`,
  );

  const mainApplication = new File(mainApplicationPath);

  const mainApplicationContent = await mainApplication.readFile("utf8");
  const packageMA = `package ${packageName}\n`;
  const requiredImports = [
    `import ${packageName}.keyboard.KeyboardPackage`,
    `import ${packageName}.notifications.NotificationPackage`,
    `import ${packageName}.nativefunctions.NativeFunctionsPackage`,
    `import ${packageName}.backgroundservice.BackgroundServicePackage`,
  ];
  const missingImports = requiredImports.filter(
    (imp) => !mainApplicationContent.includes(imp),
  );

  const newContent =
    missingImports.length > 0
      ? mainApplicationContent.replace(
          packageMA,
          [packageMA, ...missingImports, ""].join("\n"),
        )
      : mainApplicationContent;

  const getPackagesRegex = /PackageList\(this\)\.packages\.apply[^}]+}/g;
  const getPackagesMatch = newContent.match(getPackagesRegex)?.[0];

  if (!getPackagesMatch) {
    logger.error(
      chalk.red("Could not find getPackages function"),
      "add manual package in MainApplication.kt fun getPackages()",
    );
    return;
  }

  const curlyBraces = getPackagesMatch.match(/{[^}]*}/g)?.[0];
  if (!curlyBraces) {
    logger.error(
      chalk.red("Could not find curly braces in getPackages function"),
      "add manual package in MainApplication.kt fun getPackages()",
    );
    return;
  }

  const packages = [
    "KeyboardPackage()",
    "NotificationPackage()",
    "NativeFunctionsPackage()",
    "BackgroundServicePackage()",
  ];

  if (args.ARGS.testing) {
    logger.log(chalk.yellow("Testing mode: Skipping MainApplication.kt write"));
    return;
  }

  await mainApplication.writeFile(
    newContent.replace(curlyBraces, (match) => {
      const packagesNotAdded = packages.filter((pkg) => !match.includes(pkg));
      if (packagesNotAdded.length === 0) return match;
      const inner = match.slice(1, -1).trim();
      const additions = packagesNotAdded.map((p) => `add(${p})`).join("\n");
      return inner ? `{\n${inner}\n${additions}\n}` : `{\n${additions}\n}`;
    }),
  );
});

script.addStep("Add dependencies", async () => {
  const buildGradle = new File(await getPath("android/app/build.gradle"));
  const buildGradleContent = await buildGradle.readFile("utf8");

  const dependenciesToAdd = [
    'implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")',
    'implementation("org.bouncycastle:bcprov-jdk15to18:1.78.1")',
    'implementation("com.jakewharton.timber:timber:5.0.1")',
    'implementation("androidx.autofill:autofill:1.3.0")',
    'implementation("androidx.core:core-ktx:1.18.0")',
    'implementation("androidx.customview:customview:1.1.0")',
    'implementation("com.google.ai.edge.litert:litert:1.0.1")',
    'implementation("androidx.profileinstaller:profileinstaller:1.4.1")',
    'testImplementation("junit:junit:4.13.2")',
    'testImplementation("org.robolectric:robolectric:4.14.1")',
    'testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")',
    'testImplementation("androidx.test:core:1.6.1")',
  ];

  let newContent = buildGradleContent;

  dependenciesToAdd.forEach((dependency) => {
    if (!newContent.includes(dependency)) {
      newContent = newContent.replace(
        /dependencies\s*{/,
        `dependencies {\n    ${dependency}`,
      );
    }
  });

  if (!newContent.includes("noCompress")) {
    if (/androidResources\s*{/.test(newContent)) {
      newContent = newContent.replace(
        /androidResources\s*{/,
        `androidResources {\n        noCompress += ["dict"]\n        noCompress += ["tflite"]`,
      );
    } else {
      newContent = newContent.replace(
        /android\s*{/,
        `android {\n    androidResources {\n        noCompress += ["dict"]\n        noCompress += ["tflite"]\n    }`,
      );
    }
  } else if (!newContent.includes('"tflite"')) {
    newContent = newContent.replace(
      /noCompress\s*\+=\s*\["dict"\]/,
      `noCompress += ["dict"]\n        noCompress += ["tflite"]`,
    );
  }

  if (
    /buildTypes\s*{/.test(newContent) &&
    !newContent.includes("benchmark {")
  ) {
    newContent = newContent.replace(
      /buildTypes\s*{/,
      `buildTypes {\n        benchmark {\n            initWith release\n            signingConfig signingConfigs.debug\n            matchingFallbacks = ['release']\n            debuggable false\n        }`,
    );
  }

  if (!newContent.includes("unitTests.returnDefaultValues")) {
    newContent = newContent.replace(
      /android\s*{/,
      `android {\n    testOptions {\n        unitTests.returnDefaultValues = true\n        unitTests.includeAndroidResources = true\n    }`,
    );
  } else if (!newContent.includes("unitTests.includeAndroidResources")) {
    newContent = newContent.replace(
      /unitTests\.returnDefaultValues\s*=\s*true/,
      `unitTests.returnDefaultValues = true\n        unitTests.includeAndroidResources = true`,
    );
  }

  if (args.ARGS.testing) {
    logger.log(
      chalk.yellow("Testing mode: Skipping build.gradle dependencies write"),
    );
    return;
  }

  await buildGradle.writeFile(newContent);
});

script.addStep("Configure benchmark module", async () => {
  if (args.ARGS.testing) {
    logger.log(
      chalk.yellow("Testing mode: Skipping benchmark module configuration"),
    );
    return;
  }

  const settingsGradlePath = path.resolve(
    script.PATHS.app,
    "android",
    "settings.gradle",
  );
  const settingsGradleFile = new File(settingsGradlePath);
  if (await settingsGradleFile.exists()) {
    const settingsContent = await settingsGradleFile.readFile("utf8");
    if (
      !settingsContent.includes("include ':benchmark'") &&
      !settingsContent.includes('include ":benchmark"')
    ) {
      await settingsGradleFile.writeFile(
        `${settingsContent.trimEnd()}\ninclude ':benchmark'\n`,
        "utf8",
      );
    }
  }

  const benchmarkManifestPath = path.resolve(
    script.PATHS.app,
    "android",
    "benchmark",
    "src",
    "main",
    "AndroidManifest.xml",
  );
  const benchmarkManifestFile = new File(benchmarkManifestPath);
  await benchmarkManifestFile.mkdir({ recursive: true });
  await benchmarkManifestFile.writeFile(
    `<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n    <queries>\n        <package android:name="${packageName}" />\n    </queries>\n</manifest>\n`,
    "utf8",
  );

  const benchmarkGradlePath = path.resolve(
    script.PATHS.app,
    "android",
    "benchmark",
    "build.gradle",
  );
  const benchmarkGradleFile = new File(benchmarkGradlePath);
  await benchmarkGradleFile.mkdir({ recursive: true });
  await benchmarkGradleFile.writeFile(
    `apply plugin: "com.android.test"
apply plugin: "org.jetbrains.kotlin.android"

android {
    namespace "${packageName}.benchmark"
    compileSdk rootProject.ext.compileSdkVersion

    compileOptions {
        sourceCompatibility JavaVersion.VERSION_17
        targetCompatibility JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    defaultConfig {
        minSdkVersion rootProject.ext.minSdkVersion
        targetSdkVersion rootProject.ext.targetSdkVersion
        testInstrumentationRunner "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR,LOW-BATTERY,UNLOCKED"
    }

    buildTypes {
        benchmark {
            debuggable true
            signingConfig debug.signingConfig
            matchingFallbacks = ["release"]
        }
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

dependencies {
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.espresso:espresso-core:3.6.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.3.3")
}
`,
    "utf8",
  );
});

script.addStep("Edit packaging options", async () => {
  const buildGradle = new File(await getPath("android/app/build.gradle"));
  const buildGradleContent = await buildGradle.readFile("utf8");

  const match = buildGradleContent.match(/packagingOptions\s*{[^}]*}/g)?.[0];
  if (!match) {
    logger.error(
      chalk.red("Could not find packagingOptions block in build.gradle"),
    );
    return;
  }

  const pickFirstRules = [
    'pickFirst "lib/arm64-v8a/libcrypto.so"',
    'pickFirst "lib/armeabi-v7a/libcrypto.so"',
    'pickFirst "lib/x86/libcrypto.so"',
    'pickFirst "lib/x86_64/libcrypto.so"',
  ];
  const missingRules = pickFirstRules.filter((rule) => !match.includes(rule));
  const newBlock =
    missingRules.length > 0
      ? match.replace("{", `{\n        ${missingRules.join("\n        ")}\n`)
      : match;

  if (args.ARGS.testing) {
    logger.log(chalk.yellow("Testing mode: Skipping build.gradle write"));
    return;
  }

  await buildGradle.writeFile(buildGradleContent.replace(match, newBlock));
});

const extractExistingStringNames = (xmlContent: string): Set<string> => {
  const names = new Set<string>();
  const regex = /<string\b[^>]*\bname="([^"]+)"/g;
  let match: RegExpExecArray | null;
  while ((match = regex.exec(xmlContent)) !== null) {
    names.add(match[1]);
  }
  return names;
};

const mergeMissingStringEntries = (
  targetXml: string,
  sectionXml: string,
): string => {
  const existingNames = extractExistingStringNames(targetXml);
  const entryRegex = /<string\b[^>]*\bname="([^"]+)"[^>]*>[\s\S]*?<\/string>/g;
  const entriesToAdd: string[] = [];
  let match: RegExpExecArray | null;
  while ((match = entryRegex.exec(sectionXml)) !== null) {
    if (!existingNames.has(match[1])) {
      entriesToAdd.push(`    ${match[0].trim()}`);
      existingNames.add(match[1]);
    }
  }
  if (entriesToAdd.length === 0) return targetXml;
  return targetXml.replace(
    /<\/(resource|resources)>/g,
    `${entriesToAdd.join("\n")}\n</$1>`,
  );
};

script.addStep("add to xml", async () => {
  const stringsXMLPathEn = await getPath(
    "android/app/src/main/res/values/strings.xml",
  );
  const stringsXMLPathEs = path.resolve(
    script.PATHS.app,
    "android/app/src/main/res/values-es/strings.xml",
  );
  const stringsPathNative = await getPath("native/strings.xml");

  const stringsNative = await new File(stringsPathNative).readFile("utf8");

  const es = stringsNative.match(/<es>[\s\S]*<\/es>/g)?.[0];
  const en = stringsNative.match(/<en>[\s\S]*<\/en>/g)?.[0];

  if (!es || !en) {
    logger.error(
      chalk.red("Could not find <en> or <es> sections in native strings.xml"),
    );
    return;
  }

  const stringsDefault = await new File(stringsXMLPathEn).readFile("utf8");
  const stringsEsFile = new File(stringsXMLPathEs);
  const stringsEsExisting = (await stringsEsFile.exists())
    ? await stringsEsFile.readFile("utf8")
    : "";
  const stringsEsBase = stringsEsExisting.includes("</resource")
    ? stringsEsExisting
    : stringsDefault;

  const newEn = mergeMissingStringEntries(
    stringsDefault,
    en.replace(/<\/?en>/g, ""),
  );

  const newEs = mergeMissingStringEntries(
    stringsEsBase,
    es.replace(/<\/?es>/g, ""),
  );

  if (args.ARGS.testing) {
    logger.log(chalk.yellow("Testing mode: Skipping strings.xml write"));
    return;
  }

  await new Directory(path.dirname(stringsXMLPathEs)).mkdir({
    recursive: true,
  });

  await Promise.all([
    new File(stringsXMLPathEn).writeFile(newEn),
    stringsEsFile.writeFile(newEs),
  ]);
});

script.addStep("Edit memory settings", async () => {
  const gradleProperties = new File(
    path.resolve(script.PATHS.app, "android", "gradle.properties"),
  );

  let content = await gradleProperties.readFile("utf8");
  if (!content.includes("org.gradle.jvmargs")) {
    content += `\norg.gradle.jvmargs=${script.gradleOpts}\n`;
  } else {
    const match = content.match(/org\.gradle\.jvmargs=[^\n]*/);
    if (!match) {
      throw new Error("Could not find org.gradle.jvmargs in gradle.properties");
    }

    content = content.replace(
      match[0],
      `org.gradle.jvmargs=${script.gradleOpts}`,
    );
  }

  if (!args.ARGS.testing) {
    await gradleProperties.writeFile(content);
  }
});

if (process.env.NODE_ENV !== "test") {
  script.run();
}

export { script };
