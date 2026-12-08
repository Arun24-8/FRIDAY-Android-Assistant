package com.jarvis.assistant.command
import java.util.Locale
/** Deliberately rejects unsupported details rather than silently dropping them. */
class CommandParser {
    /** The message as recognized, used to keep message bodies verbatim. */
    private var original: String = ""

    private fun startOffset(lowercase: String, fragment: String): Int {
        val index = lowercase.indexOf(fragment)
        return if (index >= 0) index else 0
    }

    fun parse(input: String): CommandParseResult {
        original = input.trim()
        var text = input.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
            .replace(Regex("\\s+"), " ").removePrefix("please ")
            .removeSuffix(" please")
        // Speech recognition often prepends the wake word or a lead-in.
        for (prefix in listOf("hey friday ", "hello friday ", "hi friday ", "ok friday ", "friday ", "hey ")) {
            if (text.startsWith(prefix)) { text = text.removePrefix(prefix).trim(); break }
        }
        if (text.isEmpty()) return CommandParseResult.Conversation
        if (Regex("^(?:cancel|never ?mind|stop|abort)$").matches(text)) {
            return CommandParseResult.Action(AssistantCommand.Cancel)
        }
        // Power, reboot and silent/DND toggles cannot be performed by a normal app.
        // Answer honestly instead of falling through to the echo reply.
        Regex("^(?:turn (?:on|off)|switch (?:on|off)|power (?:on|off)|reboot|shutdown|restart|lock)" +
            "(?: (?:the|my) (?:phone|mobile|device|screen))?$").matchEntire(text)?.let {
            return clarify(
                "Android does not allow apps to switch the phone off, reboot it, or lock the screen. " +
                    "The quickest way is the power button, or the Quick Settings panel.",
            )
        }
        Regex("^(?:enable|turn on|switch to|set) (silent|silent mode|do not disturb|dnd)$|^mute (?:the )?phone$")
            .matchEntire(text)?.let {
            return clarify(
                "Silent mode and Do Not Disturb need Android's special access that cannot be granted to an app " +
                    "from here. I can lower the media volume, or open Do Not Disturb settings if you want.",
            )
        }
        parseReminder(text)?.let { return it }
        deviceCommand(text)?.let { return it }
        // Compound requests such as "open whatsapp and send a message to Amma saying I am late":
        // open the app first, then run the second clause, instead of treating the whole
        // sentence as an application name.
        Regex("^(?:open|launch|start) (?:(?:the|my) )?([a-z0-9 ]+?) (?:and|then) (.+)$")
            .matchEntire(text)?.let { m ->
            val appName = m.groupValues[1].trim()
            val continuation = m.groupValues[2].trim()
            val saved = original
            val followUp = parse(continuation)
            original = saved
            if (followUp is CommandParseResult.Action) {
                return CommandParseResult.Action(
                    AssistantCommand.OpenAppThen(appName, followUp.command),
                )
            }
        }
        val open = Regex("^(?:open|launch|start) (?:(?:the|my) )?(.*)$").matchEntire(text)
        if (open != null && !open.groupValues[1].startsWith("timer") &&
            !open.groupValues[1].startsWith("alarm")
        ) {
            val name = open.groupValues[1].trim()
            return if (name.isEmpty()) clarify("Which application should I open?")
            else CommandParseResult.Action(AssistantCommand.OpenApp(name))
        }
        if (Regex("^(?:open|launch|start)$").matches(text)) return clarify("Which application should I open?")
        parseCall(text)?.let { return it }
        parseMessage(text)?.let { return it }
        val alarm = Regex("^(?:set|create)(?: an?| the)? alarm(?: (.*))?$").matchEntire(text)
        val wake = Regex("^wake me(?: up)?(?: (.*))?$").matchEntire(text)
        val alarmFor = Regex("^alarm(?: (.*))?$").matchEntire(text)
        if (alarm != null || wake != null || alarmFor != null) {
            val detail = (alarm ?: wake ?: alarmFor)!!.groupValues[1]
                .removePrefix("for ").removePrefix("at ")
                .replace("tomorrow", " ").trim()
            return parseAlarm(detail)
        }
        val timer = Regex("^(?:set|start|create)? ?(?:an?|the)? ?timer(?: (.*))?$").matchEntire(text)
        if (timer != null) return parseTimer(timer.groupValues[1].removePrefix("for "))
        return CommandParseResult.Conversation
    }

    /** Settings, hardware toggles and simple questions answered from the device. */
    private fun deviceCommand(text: String): CommandParseResult? {
        fun onOff(rest: String): Boolean? = when (rest) {
            "on", "up", "enable", "start" -> true
            "off", "down", "disable", "stop" -> false
            else -> null
        }
        Regex("^(?:turn|switch|set|put) (?:on|off)? ?(?:the )?(wifi|wi-fi|wi fi)(?: (on|off|up|down|enable|disable|start|stop))?$")
            .matchEntire(text)?.let { m ->
                val state = onOff(m.groupValues[2])
                    ?: return clarify("Should I turn Wi-Fi on or off?")
                return CommandParseResult.Action(AssistantCommand.Wifi(state))
            }
        Regex("^(?:turn (?:on|off)|switch (?:on|off)|enable|disable) (?:the )?(wifi|wi-fi)$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.Wifi(text.startsWith("e")))
        }
        Regex("^(?:turn|switch|set) (?:the )?(bluetooth)(?: (on|off|up|down|enable|disable|start|stop))?$")
            .matchEntire(text)?.let { m ->
                val state = onOff(m.groupValues[2])
                    ?: return clarify("Should I turn Bluetooth on or off?")
                return CommandParseResult.Action(AssistantCommand.Bluetooth(state))
            }
        Regex("^(?:turn (?:on|off)|switch (?:on|off)|enable|disable) (?:the )?bluetooth$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.Bluetooth(true))
        }
        Regex("^(?:turn|switch|set) (?:the )?(flashlight|torch|flash light)(?: (on|off|up|down|enable|disable|start|stop))?$")
            .matchEntire(text)?.let { m ->
                val state = onOff(m.groupValues[2])
                    ?: return clarify("Should I turn the flashlight on or off?")
                return CommandParseResult.Action(AssistantCommand.Flashlight(state))
            }
        Regex("^(?:turn|switch|set) (on|off) (?:the )?(flashlight|torch)$").matchEntire(text)?.let { m ->
            return CommandParseResult.Action(AssistantCommand.Flashlight(m.groupValues[1] == "on"))
        }
        Regex("^(?:mute|silence)(?: the (?:phone|volume|sound))?$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.Mute)
        }
        Regex("^unmute(?: the (?:phone|volume|sound))?$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.Unmute)
        }
        Regex("^(?:set )?(?:the )?(?:volume|sound) (?:to )?(\\d{1,3})(?: percent)?$").matchEntire(text)?.let { m ->
            val percent = m.groupValues[1].toInt()
            if (percent !in 0..100) return clarify("Volume must be between 0 and 100 percent.")
            return CommandParseResult.Action(AssistantCommand.Volume(percent))
        }
        Regex("^(?:increase|raise|turn up|louder)(?: the)?(?: volume| sound)?$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.VolumeAdjust(true))
        }
        Regex("^(?:decrease|lower|turn down|quieter|reduce)(?: the)?(?: volume| sound)?$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.VolumeAdjust(false))
        }
        Regex("^(?:battery|battery level|battery status|power level|how much battery)")
            .find(text)?.let { return CommandParseResult.Action(AssistantCommand.Battery) }
        Regex("^(?:what(?:'s| is) the (?:time|what time is it)|tell me the time|time now|current time)$")
            .matchEntire(text)?.let { return CommandParseResult.Action(AssistantCommand.TellTime) }
        Regex("^(?:what(?:'s| is) (?:the )?(?:date|today|today's date)|what day is it|what is today)$")
            .matchEntire(text)?.let { return CommandParseResult.Action(AssistantCommand.TellDate) }
        Regex("^(?:list|show|what) (?:my )?(?:apps|applications|installed apps)$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.ListApps)
        }
        Regex("^(?:open|go to|show) (?:(?:the )?)?(wifi|bluetooth|display|sound|volume|battery|location|apps|airplane|data|network|date|time|language) settings$")
            .matchEntire(text)?.let { m ->
                return CommandParseResult.Action(AssistantCommand.OpenSettings(m.groupValues[1]))
            }
        Regex("^(?:open|go to) settings?$").matchEntire(text)?.let {
            return CommandParseResult.Action(AssistantCommand.OpenSettings(""))
        }
        Regex("^(?:search (?:the web )?(?:for )?|google |search for )(.+)$").matchEntire(text)?.let { m ->
            return CommandParseResult.Action(AssistantCommand.WebSearch(m.groupValues[1].trim()))
        }
        return null
    }

    private fun parseAlarm(detail: String): CommandParseResult {
        if (detail.isBlank()) return clarify("What time should the alarm be for? Say, for example, eight AM.")
        val normalized = detail.replace(Regex(" o'?clock"), "")
            .replace(Regex("(?:a\\.?m\\.?|in the morning)$"), "am")
            .replace(Regex("(?:p\\.?m\\.?|in the evening|at night)$"), "pm")
            .trim()
        val match = Regex("^(.+?)(?: ?(am|pm))?$").matchEntire(normalized)!!
        val time = match.groupValues[1]
        val period = match.groupValues[2]
        var hour: Int
        val minute: Int
        if (':' in time) {
            val numeric = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(time)
                ?: return invalidTime()
            hour = numeric.groupValues[1].toInt()
            minute = numeric.groupValues[2].toInt()
        } else {
            val words = time.split(' ')
            if (words.size > 1) {
                hour = number(words.first()) ?: return invalidTime()
                minute = number(words.drop(1).joinToString(" ")) ?: return invalidTime()
            } else {
                hour = number(time) ?: return invalidTime()
                minute = 0
            }
        }
        if (minute !in 0..59) return invalidTime()
        if (period.isNotEmpty()) {
            if (hour !in 1..12) return invalidTime()
            hour = hour % 12 + if (period == "pm") 12 else 0
        } else {
            if (hour !in 0..23) return invalidTime()
            // Without AM/PM, assume the next occurrence of that time, which is what users
            // almost always mean for "set alarm for 8" (next 8:00 from now).
        }
        return CommandParseResult.Action(AssistantCommand.SetAlarm(hour, minute))
    }

    private fun parseTimer(detail: String): CommandParseResult {
        if (detail.isBlank()) return clarify("How long should the timer run? Please give a duration, for example five minutes.")
        val part = Regex("([a-z0-9 -]+?) (hours?|minutes?|seconds?)(?: and |,? |$)")
        val matches = part.findAll(detail).toList()
        if (matches.isEmpty() || matches.joinToString("") { it.value } != detail) {
            return clarify("Please give a timer duration in whole hours, minutes, or seconds, such as five minutes.")
        }
        var seconds = 0L
        for (match in matches) {
            val quantity = number(match.groupValues[1].trim())
                ?: return clarify("I couldn't understand that duration. Try five minutes or one hour and ten minutes.")
            val unit = match.groupValues[2]
            seconds += quantity.toLong() * when {
                unit.startsWith("hour") -> 3600
                unit.startsWith("minute") -> 60
                else -> 1
            }
        }
        if (seconds !in 1..Int.MAX_VALUE.toLong()) return clarify("The timer duration must be positive and within Android's supported range.")
        return CommandParseResult.Action(AssistantCommand.SetTimer(seconds.toInt()))
    }

    private fun parseReminder(text: String): CommandParseResult? {
        if (Regex("^(?:list|show) (?:my )?reminders$").matches(text)) {
            return CommandParseResult.Action(AssistantCommand.ListReminders)
        }
        val cancel = Regex("^(?:cancel|delete|remove) (?:my )?reminder(?: (?:number )?(\\d+))?$")
            .matchEntire(text)
        if (cancel != null) {
            val id = cancel.groupValues[1].toLongOrNull()
                ?: return clarify("Say “cancel reminder” followed by its ID from “list reminders.”")
            if (id <= 0L) return clarify("The reminder ID must be a positive number.")
            return CommandParseResult.Action(AssistantCommand.CancelReminder(id))
        }

        val reminderPrefix = Regex("^(?:remind me(?: to)?|set (?:a )?reminder(?: to)?)(?: |$)")
        if (!reminderPrefix.containsMatchIn(text)) return null
        val match = Regex(
            "^(?:remind me(?: to)?|set (?:a )?reminder(?: to)?) (.+) in " +
                "([a-z0-9 -]+?) (seconds?|minutes?|hours?|days?)$",
        ).matchEntire(text) ?: return clarify(
            "Say what to remember and when, for example “remind me to take a break in 10 minutes.”",
        )

        val title = match.groupValues[1].trim()
        val quantity = number(match.groupValues[2].trim())
            ?: return clarify("I couldn't understand that reminder time. Use a number of seconds, minutes, hours, or days.")
        if (title.isBlank()) return clarify("What should I remind you about?")
        if (quantity == 0) return clarify("A reminder time must be greater than zero.")
        val multiplier = when {
            match.groupValues[3].startsWith("second") -> 1_000L
            match.groupValues[3].startsWith("minute") -> 60_000L
            match.groupValues[3].startsWith("hour") -> 3_600_000L
            else -> 86_400_000L
        }
        return CommandParseResult.Action(
            AssistantCommand.SetReminder(title, quantity.toLong() * multiplier),
        )
    }

    private fun parseCall(text: String): CommandParseResult? {
        val match = Regex("^(?:call|dial|phone|ring)(?: (.*))?$").matchEntire(text) ?: return null
        val words = cleanRecipient(match.groupValues[1])
        if (words.isEmpty()) return clarify("Who should I call?")
        return when (words) {
            "mother", "mommy", "mom" -> CommandParseResult.Action(AssistantCommand.CallContact("mom"))
            "father", "daddy", "dad" -> CommandParseResult.Action(AssistantCommand.CallContact("dad"))
            else -> CommandParseResult.Action(AssistantCommand.CallContact(words))
        }
    }

    /** Removes recognition filler that is never part of a contact name. */
    private fun cleanRecipient(raw: String): String {
        var name = " $raw ".lowercase(Locale.ROOT)
        for (filler in listOf(" to ", " the ", " my ", " a ", " an ", " me ", " via ", " through ", " by ", " on ")) {
            name = name.replace(filler, " ")
        }
        // Messenger suffix: "amma in whatsapp" / "amma on whatsapp".
        name = name.replace(Regex(" in (whatsapp|telegram|messenger|sms|text|messages)\\b"), " ")
        name = name.replace(Regex(" (whatsapp|telegram|messenger)\\b"), " ")
        // Speech recognition sometimes inserts a stray "i" before a name.
        name = name.trim().replace(Regex("^i (?=[a-z])"), "")
        return name.replace(Regex("\\s+"), " ").trim()
    }

    private fun parseMessage(text: String): CommandParseResult? {
        val match = Regex("^(?:send|text|message)(?: (?:a )?(?:message|sms|text))?(?: (.*))?$")
            .matchEntire(text) ?: return null
        val rest = match.groupValues[1].trim()
        if (rest.isEmpty()) return clarify("Who should I message, and what should I say?")
        // "<name> saying <body>" or "say to <name> <body>".
        val spoken = Regex("^(.+?) (?:saying|that says|stating|with message|message saying|to tell(?: him| her)?|tell(?: him| her)?) (.+)$")
            .matchEntire(rest)
            ?: Regex("^say (?:to )?(.+?) (?:that |saying )?(.+)$").matchEntire(rest)
        if (spoken != null) {
            val name = cleanRecipient(spoken.groupValues[1])
            if (name.isEmpty()) return clarify("Who should I message?")
            val spokenBody = spoken.groupValues[2]
            val body = original.substring(
                startOffset(text, spokenBody),
                startOffset(text, spokenBody) + spokenBody.length,
            )
            return CommandParseResult.Action(
                AssistantCommand.MessageContact(name, body.trim()),
            )
        }
        val name = cleanRecipient(rest)
        if (name.isEmpty()) return clarify("Who should I message, and what should I say?")
        return CommandParseResult.Action(AssistantCommand.MessageContact(name, ""))
    }

    private fun number(raw: String): Int? {
        raw.toIntOrNull()?.let { return it.takeIf { value -> value >= 0 } }
        val words = raw.replace('-', ' ').split(' ')
        val small = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
        if (words.size == 1) {
            val index = small.indexOf(raw)
            if (index >= 0) return index
        }
        val tens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)
        val base = tens[words.first()] ?: return null
        if (words.size == 1) return base
        if (words.size != 2) return null
        val last = small.indexOf(words[1])
        return if (last in 1..9) base + last else null
    }

    private fun clarify(message: String) = CommandParseResult.Clarification(message)
    private fun invalidTime() = clarify("I couldn't use that alarm time. Please say a valid time such as eight thirty AM or 20:30. Dates and repeating alarms are not supported yet.")
}
