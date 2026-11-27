# OpenCC runtime compatibility

`opencc-1.4.2.js` is OpenCC 1.4.2's bundled browser library, also used by source scripts.
Its syntax is lowered with Babel 7 (`@babel/core` 7.29.13, `@babel/preset-env` 7.29.14,
`targets: {ie: '11'}`, `modules: false`, `compact: true`, `comments: false`).
This preserves the dictionary and conversion API while allowing the same asset to run in
Android Rhino, iOS QuickJS, and the reader WebView. The licenses are retained alongside it.
The Gradle `generateSourceLibraries` task embeds a raw-DEFLATE copy of this file;
it does not download or run npm packages during an application build.
