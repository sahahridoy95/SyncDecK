package app.syncdeck.ui

/** Bangla words for the short labels in the app. Anything not listed stays in English. */
object Bn {
    @Volatile var on = false

    private val m = mapOf(
        "Home" to "হোম", "Transfers" to "ট্রান্সফার", "Settings" to "সেটিংস", "Files" to "ফাইল", "Remote" to "রিমোট",
        "Watch screen" to "স্ক্রিন দেখুন", "Game pad" to "গেমপ্যাড", "Ring" to "বাজান", "Share screen" to "স্ক্রিন শেয়ার",
        "Pause all" to "সব থামান", "Mute all" to "সব মিউট", "On this Wi-Fi" to "এই ওয়াই-ফাইয়ে",
        "Open SyncDecK on another device on this Wi-Fi." to "এই ওয়াই-ফাইয়ের আরেকটি ডিভাইসে SyncDecK খুলুন।",
        "No transfers yet." to "এখনো কোনো ট্রান্সফার নেই।", "Pad" to "প্যাড", "Keys" to "কী", "Media" to "মিডিয়া", "Apps" to "অ্যাপ",
        "Power" to "পাওয়ার", "Look" to "চেহারা", "Mode" to "মোড", "Colour" to "রং", "Auto" to "অটো", "Dark" to "ডার্ক", "Light" to "লাইট",
        "Language" to "ভাষা", "Allow" to "অনুমতি", "Open" to "খুলুন", "About" to "পরিচিতি", "Up" to "ওপরে", "Down" to "নিচে",
        "Left" to "বামে", "Right" to "ডানে", "OK" to "ঠিক আছে", "Back" to "পেছনে", "Menu" to "মেনু", "Arrows" to "তীর",
        "Shortcuts" to "শর্টকাট", "Type" to "লিখুন", "Keyboard" to "কীবোর্ড", "Left click" to "বাম ক্লিক", "Right click" to "ডান ক্লিক",
        "Playback" to "প্লেব্যাক", "Previous" to "আগের", "Next" to "পরের", "Play / Pause" to "চালু / বন্ধ", "Volume" to "ভলিউম",
        "Volume +" to "ভলিউম +", "Volume -" to "ভলিউম -", "Mute" to "মিউট", "Brightness" to "ব্রাইটনেস", "Dimmer" to "কম", "Brighter" to "বেশি",
        "Clipboard" to "ক্লিপবোর্ড", "Get" to "আনুন", "Send" to "পাঠান", "Open an app" to "অ্যাপ খুলুন", "Running programs" to "চলমান প্রোগ্রাম",
        "Refresh list" to "তালিকা নতুন করুন", "Close" to "বন্ধ", "Lock" to "লক", "Sleep" to "স্লিপ", "Screen off" to "স্ক্রিন বন্ধ",
        "Restart" to "রিস্টার্ট", "Shut down" to "শাটডাউন", "Cancel" to "বাতিল", "Update now" to "এখনই আপডেট", "New version ready" to "নতুন ভার্সন তৈরি",
        "Check for updates" to "আপডেট খুঁজুন", "Quit SyncDecK" to "SyncDecK বন্ধ করুন", "SyncDecK is on" to "SyncDecK চালু",
        "SyncDecK is switched off" to "SyncDecK বন্ধ আছে", "Turn on" to "চালু করুন", "Switch off automatically" to "নিজে নিজে বন্ধ হবে",
        "From " to "শুরু ", "To " to "শেষ ", "Speed limit" to "গতির সীমা", "Power " to "পাওয়ার ", "Audio" to "অডিও", "Subtitles" to "সাবটাইটেল",
        "Sound fix" to "সাউন্ড ঠিক", "Fit" to "ফিট", "Pause" to "থামান", "Play" to "চালান", "Loading..." to "লোড হচ্ছে...", "Connecting..." to "সংযোগ হচ্ছে...",
        "Free and open source. No cloud. Your devices talk over your own Wi-Fi." to "বিনামূল্যে ও ওপেন সোর্স। ক্লাউড নেই। ডিভাইসগুলো আপনার ওয়াই-ফাইয়েই কথা বলে।",
        "Developer  Hridoy Saha" to "ডেভেলপার  হৃদয় সাহা", "Made with  Claude and GitHub" to "তৈরি  Claude ও GitHub দিয়ে",
        "Connected" to "সংযুক্ত", "Offline" to "অফলাইন", "Tap to pair" to "পেয়ার করতে ট্যাপ করুন", "Edit keys" to "কী বদলান", "Exit" to "বের হোন",
        "Nothing open." to "কিছু খোলা নেই।", "Install updates" to "আপডেট ইনস্টল", "Brightness control" to "ব্রাইটনেস নিয়ন্ত্রণ",
        "TV remote service" to "টিভি রিমোট সার্ভিস", "Files and notifications" to "ফাইল ও নোটিফিকেশন", "Updated" to "আপডেট হয়েছে",
        "Downloading..." to "ডাউনলোড হচ্ছে...", "Installing..." to "ইনস্টল হচ্ছে..."
    )

    fun tr(s: String): String = if (on) (m[s] ?: s) else s
}
