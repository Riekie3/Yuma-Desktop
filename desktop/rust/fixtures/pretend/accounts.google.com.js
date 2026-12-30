// Pretend page for check runs (tools/browser.ps1): Google's sign-in, which goes on to YouTube Music.
// Everything here is made up; nothing comes from or goes to Google.
document.title = 'Pretend sign-in';
document.body.style.font = '15px Segoe UI, sans-serif';
document.body.innerHTML = '<h2>Pretend sign-in page</h2><p>Nothing is typed here.</p><input aria-label="Email" placeholder="made up">';
document.cookie = 'PRETEND_STEP=1; path=/; secure';
setTimeout(function () { location.href = 'https://music.youtube.com/'; }, 6000);
