// Pretend page: Spotify's sign-in, which goes on to the web player.
document.title = 'Pretend Spotify sign-in';
document.body.innerHTML = '<h2>Pretend Spotify sign-in page</h2>';
setTimeout(function () { location.href = 'https://open.spotify.com/'; }, 3000);
