// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Starts Java inside this process and carries text both ways.
use jni_sys::*;
use std::ffi::{CStr, CString, c_void};
use std::ptr::null_mut;
use std::sync::OnceLock;
use std::sync::mpsc::{Receiver, Sender, channel};
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryW, SetDllDirectoryW};
use windows::core::{HSTRING, Result, s};

static EVENTS: OnceLock<Sender<Vec<u8>>> = OnceLock::new();

/// `Brain.event` on the Kotlin side. Any thread. Only puts the text in the queue; the real
/// program also posts one message to its window here. Must not panic.
extern "system" fn on_event(env: *mut JNIEnv, _class: jclass, text: jbyteArray) {
    // SAFETY: Java passes a valid environment for this thread and a live array.
    unsafe {
        let jni = &(**env).v1_6;
        let length = (jni.GetArrayLength)(env, text);
        let mut bytes = vec![0u8; length.max(0) as usize];
        (jni.GetByteArrayRegion)(env, text, 0, length, bytes.as_mut_ptr().cast());
        if let Some(events) = EVENTS.get() {
            let _ = events.send(bytes);
        }
    }
}

/// The Kotlin half. Use it only on the thread that made it: the environment belongs to it.
pub struct Brain {
    env: *mut JNIEnv,
    class: jclass,
    start: jmethodID,
    call: jmethodID,
}

impl Brain {
    /// `runtime`: the Java folder. `options`: Java's own options, each as one text.
    pub fn load(runtime: &str, options: &[String]) -> Result<(Self, Receiver<Vec<u8>>)> {
        let (sender, events) = channel();
        let _ = EVENTS.set(sender);
        // SAFETY: the calls follow the JNI invocation rules; every pointer lives long enough.
        unsafe {
            // jvm.dll needs the C runtime files that lie one folder up.
            SetDllDirectoryW(&HSTRING::from(format!(r"{runtime}\bin")))?;
            let library = LoadLibraryW(&HSTRING::from(format!(r"{runtime}\bin\server\jvm.dll")))?;
            type Create = extern "system" fn(*mut *mut JavaVM, *mut *mut c_void, *mut c_void) -> jint;
            let create = GetProcAddress(library, s!("JNI_CreateJavaVM")).expect("not a Java library");
            let create: Create = std::mem::transmute(create);

            let texts: Vec<CString> =
                options.iter().map(|o| CString::new(o.as_str()).expect("zero in an option")).collect();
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
            let (mut vm, mut env) = (null_mut(), null_mut());
            let result = create(&mut vm, &mut env, (&raw mut args).cast());
            assert_eq!(result, JNI_OK, "Java did not start");
            let env: *mut JNIEnv = env.cast();
            let jni = &(**env).v1_6;

            let class = (jni.FindClass)(env, c"app/yumadesktop/brain/Brain".as_ptr());
            if class.is_null() {
                (jni.ExceptionDescribe)(env);
                panic!("the Kotlin half is not on the class path");
            }
            let native = JNINativeMethod {
                name: c"event".as_ptr().cast_mut(),
                signature: c"([B)V".as_ptr().cast_mut(),
                fnPtr: on_event as *mut c_void,
            };
            assert_eq!((jni.RegisterNatives)(env, class, &native, 1), JNI_OK);
            let method = |name: &CStr| (jni.GetStaticMethodID)(env, class, name.as_ptr(), c"([B)V".as_ptr());
            Ok((Self { env, class, start: method(c"start"), call: method(c"call") }, events))
        }
    }

    pub fn start(&self, options: &str) {
        self.send(self.start, options);
    }

    pub fn call(&self, command: &str) {
        self.send(self.call, command);
    }

    fn send(&self, method: jmethodID, text: &str) {
        // SAFETY: same thread as `load`; the array reference is released before returning.
        unsafe {
            let (env, jni) = (self.env, &(**self.env).v1_6);
            let length = text.len() as jint;
            let bytes = (jni.NewByteArray)(env, length);
            (jni.SetByteArrayRegion)(env, bytes, 0, length, text.as_ptr().cast());
            (jni.CallStaticVoidMethodA)(env, self.class, method, &jvalue { l: bytes });
            if (jni.ExceptionCheck)(env) {
                (jni.ExceptionDescribe)(env);
                (jni.ExceptionClear)(env);
            }
            (jni.DeleteLocalRef)(env, bytes);
        }
    }
}
