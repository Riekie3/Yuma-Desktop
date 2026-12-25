// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Java inside this process: docs/desktop/PLAN-RUST-REBUILD.md sections 4.5 and 7.1.

use crate::inbox::Inbox;
use crate::{BrainFiles, StartError};
use jni_sys::*;
use std::ffi::{CStr, CString, c_void};
use std::path::PathBuf;
use std::ptr::null_mut;
use std::sync::{Arc, OnceLock};
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryW, SetDllDirectoryW};
use windows::core::{HSTRING, s};

/// Java's own options (measured 2026-12-25, see the plan).
const OPTIONS: &str = "-Xmx160m -Xms16m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k \
     -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20 -XX:ReservedCodeCacheSize=48m -Xrs";

/// Set when Java is about to be created: there is one Java per program.
static EVENTS: OnceLock<Arc<Inbox>> = OnceLock::new();

/// The files of a [`BrainFiles`], found to be there.
pub(crate) struct Checked {
    brain: PathBuf,
    jars: Vec<String>,
    logs: PathBuf,
    java_options: Vec<String>,
}

pub(crate) fn check(files: &BrainFiles) -> Result<Checked, StartError> {
    // The working folder changes before Java starts, so every path has to be a full one.
    let brain = std::path::absolute(&files.brain).map_err(|_| StartError::Missing(files.brain.clone()))?;
    let jvm = brain.join(r"java\bin\server\jvm.dll");
    let main = brain.join(r"lib\brain.jar");
    for needed in [&jvm, &main] {
        if !needed.is_file() {
            return Err(StartError::Missing(needed.clone()));
        }
    }
    let mut jars: Vec<String> = std::fs::read_dir(brain.join("lib"))
        .map_err(|_| StartError::Missing(brain.join("lib")))?
        .filter_map(|entry| entry.ok()?.file_name().into_string().ok())
        .filter(|name| name.ends_with(".jar"))
        // Relative: the class path is read in the PC's code page, the folder above need not be in it.
        .map(|name| format!(r"lib\{name}"))
        .collect();
    jars.sort();
    Ok(Checked { brain, jars, logs: files.logs.clone(), java_options: files.java_options.clone() })
}

/// `Brain.event` on the Kotlin side, called from any of Java's threads. Must not panic.
extern "system" fn on_event(env: *mut JNIEnv, _class: jclass, text: jbyteArray) {
    if text.is_null() {
        return;
    }
    // SAFETY: Java passes a valid environment for this thread and a live array.
    unsafe {
        let jni = &(**env).v1_6;
        let length = (jni.GetArrayLength)(env, text);
        let mut bytes = vec![0u8; length.max(0) as usize];
        (jni.GetByteArrayRegion)(env, text, 0, length, bytes.as_mut_ptr().cast());
        if let Some(inbox) = EVENTS.get() {
            inbox.push(bytes);
        }
    }
}

/// The running Java. Belongs to the thread that made it: the environment is that thread's.
pub(crate) struct Java {
    env: *mut JNIEnv,
    class: jclass,
    start: jmethodID,
    call: jmethodID,
}

impl Java {
    pub fn start(files: &Checked, inbox: Arc<Inbox>) -> Result<Self, StartError> {
        let java = files.brain.join("java");
        let wrong = |what: &str| StartError::WrongFiles(what.to_string());
        // SAFETY: the calls follow the JNI invocation rules; every pointer lives long enough.
        unsafe {
            // jvm.dll needs the C runtime files that lie one folder up.
            SetDllDirectoryW(&HSTRING::from(java.join("bin").as_os_str())).map_err(|_| wrong("java"))?;
            let library = LoadLibraryW(&HSTRING::from(java.join(r"bin\server\jvm.dll").as_os_str()))
                .map_err(|_| wrong("jvm.dll"))?;
            type Create = extern "system" fn(*mut *mut JavaVM, *mut *mut c_void, *mut c_void) -> jint;
            let create = GetProcAddress(library, s!("JNI_CreateJavaVM")).ok_or_else(|| wrong("jvm.dll"))?;
            let create: Create = std::mem::transmute(create);

            std::env::set_current_dir(&files.brain).map_err(|_| wrong("the app's folder"))?;
            let mut options = vec![format!("-Djava.class.path={}", files.jars.join(";"))];
            options.extend(OPTIONS.split_whitespace().map(String::from));
            options.push(format!(r"-XX:ErrorFile={}\crash-%p.log", files.logs.display()));
            options.extend(files.java_options.iter().cloned());
            let texts = options
                .into_iter()
                .map(CString::new)
                .collect::<Result<Vec<_>, _>>()
                .map_err(|_| wrong("an option"))?;
            let mut list: Vec<JavaVMOption> = texts
                .iter()
                .map(|t| JavaVMOption { optionString: t.as_ptr().cast_mut(), extraInfo: null_mut() })
                .collect();
            let mut args = JavaVMInitArgs {
                version: JNI_VERSION_1_8,
                nOptions: list.len() as jint,
                options: list.as_mut_ptr(),
                ignoreUnrecognized: JNI_FALSE,
            };
            if EVENTS.set(inbox).is_err() {
                return Err(StartError::AlreadyStarted);
            }
            let (mut vm, mut env) = (null_mut(), null_mut());
            match create(&mut vm, &mut env, (&raw mut args).cast()) {
                JNI_OK => {}
                JNI_ENOMEM => return Err(StartError::NoMemory),
                JNI_EVERSION => return Err(wrong("the Java version")),
                JNI_EEXIST => return Err(StartError::AlreadyStarted),
                code => return Err(StartError::Failed(code)),
            }
            let env: *mut JNIEnv = env.cast();
            let jni = &(**env).v1_6;

            let class = (jni.FindClass)(env, c"app/yumadesktop/brain/Brain".as_ptr());
            if class.is_null() {
                (jni.ExceptionClear)(env);
                return Err(wrong("brain.jar"));
            }
            let native = JNINativeMethod {
                name: c"event".as_ptr().cast_mut(),
                signature: c"([B)V".as_ptr().cast_mut(),
                fnPtr: on_event as *mut c_void,
            };
            let registered = (jni.RegisterNatives)(env, class, &native, 1) == JNI_OK;
            let method = |name: &CStr| (jni.GetStaticMethodID)(env, class, name.as_ptr(), c"([B)V".as_ptr());
            let (start, call) = (method(c"start"), method(c"call"));
            if !registered || start.is_null() || call.is_null() {
                (jni.ExceptionClear)(env);
                return Err(wrong("brain.jar"));
            }
            Ok(Self { env, class, start, call })
        }
    }

    pub fn start_brain(&self, options: &[u8]) {
        self.invoke(self.start, options);
    }

    pub fn call(&self, message: &[u8]) {
        self.invoke(self.call, message);
    }

    fn invoke(&self, method: jmethodID, text: &[u8]) {
        // SAFETY: the same thread as `start`; the array reference is released before returning.
        unsafe {
            let env = self.env;
            let jni = &(**env).v1_6;
            let Ok(length) = jint::try_from(text.len()) else { return };
            let bytes = (jni.NewByteArray)(env, length);
            if !bytes.is_null() {
                (jni.SetByteArrayRegion)(env, bytes, 0, length, text.as_ptr().cast());
                (jni.CallStaticVoidMethodA)(env, self.class, method, &jvalue { l: bytes });
            }
            if (jni.ExceptionCheck)(env) {
                (jni.ExceptionDescribe)(env);
                (jni.ExceptionClear)(env);
            }
            if !bytes.is_null() {
                (jni.DeleteLocalRef)(env, bytes);
            }
        }
    }
}
