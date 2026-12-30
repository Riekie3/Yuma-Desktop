// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Java inside this process: docs/desktop/PLAN-RUST-REBUILD.md sections 4.5 and 7.1.

use crate::inbox::Inbox;
use crate::{BrainFiles, StartError};
use jni_sys::*;
use std::ffi::{CStr, CString, c_void};
use std::path::{Path, PathBuf};
use std::ptr::null_mut;
use std::sync::{Arc, OnceLock};
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryW, SetDllDirectoryW};
use windows::core::{HSTRING, s};

/// Java's own options (measured 2026-12-25, see the plan; again 2026-12-30, R8.2 in PROGRESS.md).
/// `UsePerfData` is off so that Java does not wake 20 times a second to count things for
/// monitoring programs nobody runs here.
const OPTIONS: &str = "-Xmx160m -Xms16m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k \
     -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20 -XX:ReservedCodeCacheSize=48m -XX:-UsePerfData -Xrs";

/// Set when Java is about to be created: there is one Java per program.
static EVENTS: OnceLock<Arc<Inbox>> = OnceLock::new();

/// What to do when Java wants to end the program on its own (a damaged Java, or a crash in it).
static ENDED: OnceLock<Box<dyn Fn(i32) + Send + Sync>> = OnceLock::new();

pub(crate) fn set_ended(handler: Box<dyn Fn(i32) + Send + Sync>) {
    let _ = ENDED.set(handler);
}

/// Java's `exit` hook: called instead of a silent end. If this returns, Java ends the program.
extern "system" fn on_exit(code: jint) {
    if let Some(ended) = ENDED.get() {
        ended(code);
    }
}

/// Java's `abort` hook.
extern "system" fn on_abort() {
    on_exit(-1);
}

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

/// Java's own classes are all in one file. A Java whose file is damaged or cut short ends the
/// program without a word, or crashes it, so the file's own list of what it holds is read here:
/// a header of seven numbers, two tables of `length` numbers, the entries, their names, the data.
fn check_modules(file: &Path) -> Result<(), StartError> {
    let mut opened = std::fs::File::open(file).map_err(|_| StartError::Missing(file.to_owned()))?;
    let size = opened.metadata().map_or(0, |about| about.len());
    let whole = needed_size(&mut opened).is_some_and(|needed| needed <= size);
    if whole { Ok(()) } else { Err(StartError::WrongFiles(r"java\lib\modules".to_owned())) }
}

/// How long a Java image file has to be to hold all that its index names. None: not such a file.
fn needed_size(file: &mut impl std::io::Read) -> Option<u64> {
    let mut header = [0; 28];
    file.read_exact(&mut header).ok()?;
    let number = |bytes: &[u8]| bytes.try_into().ok().map(u32::from_le_bytes);
    // The mark of a Java image file.
    if number(&header[..4])? != 0xCAFE_DADA {
        return None;
    }
    let length = number(&header[16..20])? as usize;
    let (entries, names) = (number(&header[20..24])? as usize, number(&header[24..28])? as u64);
    // The real one is some 400 KB; a damaged number must not ask for all the memory.
    let index = length.checked_mul(8)?.checked_add(entries)?;
    if index > 64 << 20 {
        return None;
    }
    let mut bytes = vec![0; index];
    file.read_exact(&mut bytes).ok()?;
    let (tables, entries) = bytes.split_at(length * 8);
    let mut data = 0;
    for start in tables[length * 4..].as_chunks::<4>().0 {
        // One entry: (kind, how many bytes) in one byte, then the value, until a kind of 0.
        let mut rest = entries.get(u32::from_le_bytes(*start) as usize..)?;
        let (mut offset, mut packed, mut full) = (0, 0, 0);
        while let Some((&first, after)) = rest.split_first() {
            if first >> 3 == 0 {
                break;
            }
            let (value, after) = after.split_at_checked(usize::from(first & 7) + 1)?;
            let value = value.iter().fold(0u64, |sum, &byte| (sum << 8) | u64::from(byte));
            match first >> 3 {
                5 => offset = value,
                6 => packed = value,
                7 => full = value,
                _ => {}
            }
            rest = after;
        }
        data = data.max(offset.checked_add(if packed == 0 { full } else { packed })?);
    }
    data.checked_add(28 + index as u64 + names)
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
            check_modules(&java.join(r"lib\modules"))?;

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
            let exit: extern "system" fn(jint) = on_exit;
            let abort: extern "system" fn() = on_abort;
            list.push(JavaVMOption {
                optionString: c"exit".as_ptr().cast_mut(),
                extraInfo: exit as *mut c_void,
            });
            list.push(JavaVMOption {
                optionString: c"abort".as_ptr().cast_mut(),
                extraInfo: abort as *mut c_void,
            });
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
        // The brain tells of its own failures; this is for one that comes before it can.
        if !self.invoke(self.start, options)
            && let Some(inbox) = EVENTS.get()
        {
            inbox.push(br#"{"failed":{"code":"START"}}"#.to_vec());
        }
    }

    pub fn call(&self, message: &[u8]) {
        self.invoke(self.call, message);
    }

    /// False when the call could not be made or ended in an exception.
    fn invoke(&self, method: jmethodID, text: &[u8]) -> bool {
        // SAFETY: the same thread as `start`; the array reference is released before returning.
        unsafe {
            let env = self.env;
            let jni = &(**env).v1_6;
            let Ok(length) = jint::try_from(text.len()) else { return false };
            let bytes = (jni.NewByteArray)(env, length);
            if !bytes.is_null() {
                (jni.SetByteArrayRegion)(env, bytes, 0, length, text.as_ptr().cast());
                (jni.CallStaticVoidMethodA)(env, self.class, method, &jvalue { l: bytes });
            }
            let threw = (jni.ExceptionCheck)(env);
            if threw {
                (jni.ExceptionDescribe)(env);
                (jni.ExceptionClear)(env);
            }
            if !bytes.is_null() {
                (jni.DeleteLocalRef)(env, bytes);
            }
            !bytes.is_null() && !threw
        }
    }
}

#[cfg(test)]
mod tests {
    use super::needed_size;

    /// An image of one file of five bytes: its offset is 3 and nothing is packed.
    fn image() -> Vec<u8> {
        let entry = [5 << 3, 3, 7 << 3, 5, 0, 0];
        let mut bytes = Vec::new();
        for number in [0xCAFE_DADA, 0x0001_0000, 0, 1, 1, entry.len() as u32, 2, 0, 0] {
            bytes.extend(u32::to_le_bytes(number));
        }
        bytes.extend(entry);
        bytes
    }

    #[test]
    fn the_index_says_how_long_java_has_to_be() {
        // Header, two tables, entry, two bytes of names, then data up to 3 + 5.
        assert_eq!(needed_size(&mut image().as_slice()), Some(28 + 8 + 6 + 2 + 8));
        assert_eq!(needed_size(&mut &image()[..30]), None);
        assert_eq!(needed_size(&mut b"damaged damaged damaged damaged ".as_slice()), None);
    }
}
