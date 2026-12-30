// Pretend page: YouTube Music after signing in. Made-up cookies and page settings.
document.cookie = 'SAPISID=made-up-sapisid; domain=.youtube.com; path=/; secure';
document.cookie = '__Secure-3PAPISID=made-up-3papisid; domain=.youtube.com; path=/; secure';
var settings = document.createElement('script');
settings.type = 'application/json';
settings.textContent = '{"VISITOR_DATA":"made-up-visitor","DATASYNC_ID":"made-up-account||"}';
document.body.appendChild(settings);
