package com.kzhovn.todoapp.data

// A link in typed text (quick add's), as a note's bare URLs are found by NoteMarkdown's autolink.
internal val URL = Regex("https?://\\S+")
