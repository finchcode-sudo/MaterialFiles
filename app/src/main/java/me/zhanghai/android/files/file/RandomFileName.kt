package me.zhanghai.android.files.file

import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Random, harmless-looking file names (word lists, dates, timestamps) for hiding encrypted files. */
object RandomFileName {
    private val random = SecureRandom()

    private val WORDS = arrayOf(
        "google", "microsoft", "apple", "amazon", "facebook", "twitter", "instagram",
        "whatsapp", "telegram", "signal", "zoom", "slack", "discord", "reddit", "netflix",
        "spotify", "uber", "airbnb", "dropbox", "box", "salesforce", "oracle", "ibm", "hp",
        "dell", "cisco", "vmware", "sap", "adobe", "autodesk", "nokia", "ericsson", "motorola",
        "lg", "sony", "panasonic", "philips", "samsung", "xiaomi", "huawei", "oppo", "vivo",
        "zte", "lenovo", "asus", "acer", "gigabyte", "msi", "coolpad", "oneplus", "blackberry",
        "htc", "sharp", "fujitsu", "nec", "olympus", "canon", "nikon", "fujifilm", "alibaba",
        "tencent", "baidu", "meizu", "gionee", "hisense", "tcl", "skyworth", "konka",
        "changhong", "haier", "gree", "midea", "galanz", "supor", "joyoung", "roborock",
        "ecovacs", "dji", "xiaopeng", "nio", "geely", "chery", "byd", "greatwall", "changan",
        "dongfeng", "android", "ios", "windows", "linux", "unix", "macos", "tvos", "watchos",
        "kernel", "driver", "firmware", "bootloader", "recovery", "ota", "adb", "fastboot",
        "twrp", "magisk", "supersu", "busybox", "terminal", "shell", "bash", "zsh", "fish",
        "ssh", "ssl", "tls", "https", "http", "ftp", "smtp", "pop3", "imap", "dns", "dhcp",
        "nfs", "samba", "ldap", "kerberos", "nfc", "bluetooth", "wifi", "5g", "4g", "lte",
        "gps", "glonass", "galileo", "beidou", "zigbee", "thread", "matter", "homekit",
        "alexa", "assistant", "siri", "bixby", "cortana", "heygoogle", "java", "kotlin",
        "python", "ruby", "php", "swift", "rust", "go", "golang", "cplusplus", "csharp",
        "javascript", "typescript", "html", "css", "scss", "less", "sql", "plsql", "mongodb",
        "redis", "elasticsearch", "graphql", "rest", "soap", "xml", "json", "yaml", "toml",
        "protobuf", "dart", "flutter", "react", "vue", "angular", "svelte", "solidjs", "qwik",
        "alpine", "stimulus", "htmx", "wasm", "assembly", "fortran", "pascal", "ada", "lisp",
        "scheme", "clojure", "elixir", "erlang", "spring", "hibernate", "mybatis", "struts",
        "jquery", "bootstrap", "tailwind", "reactnative", "xamarin", "cocos", "unity",
        "unreal", "godot", "opencv", "tensorflow", "pytorch", "keras", "scikit", "numpy",
        "pandas", "matplotlib", "django", "flask", "fastapi", "rails", "laravel", "symfony",
        "codeigniter", "cakephp", "phoenix", "groovy", "scala", "haskell", "nodejs", "deno",
        "bun", "express", "nestjs", "nextjs", "nuxtjs", "gatsby", "remix", "swiftui", "mysql",
        "postgresql", "sqlite", "cassandra", "memcached", "solr", "clickhouse", "doris",
        "tidb", "oceanbase", "polardb", "gaussdb", "tair", "hbase", "hive", "spark", "flink",
        "kafka", "pulsar", "rabbitmq", "rocketmq", "activemq", "zeromq", "influxdb",
        "prometheus", "grafana", "victoriametrics", "thanos", "cortex", "loki", "tempo",
        "mimir", "alertmanager", "zookeeper", "etcd", "consul", "aws", "azure", "gcp",
        "aliyun", "tencentcloud", "baiducloud", "huaweicloud", "digitalocean", "linode",
        "vultr", "cloudflare", "fastly", "akamai", "nginx", "apache", "tomcat", "jetty",
        "undertow", "wildfly", "weblogic", "websphere", "jboss", "glassfish", "resin",
        "lighttpd", "caddy", "traefik", "envoy", "haproxy", "varnish", "squid", "dnsmasq",
        "bind", "unbound", "powerdns", "minio", "ceph", "glusterfs", "longhorn", "rancher",
        "k3s", "k8s", "openshift", "crypto", "aes", "rsa", "ecc", "sha256", "md5", "base64",
        "hex", "binary", "encrypt", "decrypt", "signature", "certificate", "firewall",
        "antivirus", "malware", "ransomware", "phishing", "spam", "hack", "exploit",
        "vulnerability", "patch", "update", "hotfix", "backdoor", "trojan", "worm", "virus",
        "rootkit", "keylogger", "adware", "spyware", "scareware", "cryptojacking",
        "blockchain", "wallet", "mining", "hashrate", "difficulty", "nonce", "merkle", "game",
        "play", "music", "video", "movie", "tv", "show", "song", "album", "podcast", "stream",
        "broadcast", "live", "vod", "drama", "comedy", "action", "adventure", "rpg", "fps",
        "mmo", "moba", "card", "puzzle", "racing", "sports", "simulation", "strategy", "board",
        "arcade", "minecraft", "fortnite", "valorant", "csgo", "dota", "lol", "wow",
        "overwatch", "diablo", "starcraft", "warcraft", "hearthstone", "pubg", "cod", "bf",
        "apex", "warzone", "destiny", "halo", "gears", "uncharted", "godofwar", "horizon",
        "zelda", "mario", "pokemon", "sonic", "pacman", "system", "core", "lib", "data",
        "cache", "temp", "tmp", "log", "cfg", "conf", "config", "settings", "preferences",
        "profile", "user", "admin", "guest", "root", "home", "dev", "prod", "test", "stage",
        "beta", "alpha", "daily", "nightly", "release", "stable", "unstable", "legacy",
        "modern", "classic", "basic", "advanced", "pro", "max", "ultra", "premium", "deluxe",
        "lite", "nano", "micro", "mini", "mega", "giga", "tera", "peta", "exa", "zetta",
        "infinity", "eternity", "forever", "never", "always", "ever", "soon", "later", "now",
        "then", "once", "twice", "thrice", "final", "initial", "first", "last", "next", "prev",
        "current", "default", "custom", "new", "old", "active", "inactive", "pending",
        "complete", "running", "stopped", "ready", "unknown", "known", "visible", "hidden",
        "normal", "emergency", "critical", "info", "debug", "trace", "error", "fatal", "warn",
        "success", "fail"
    )

    fun generate(extension: String): String {
        val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val ts = System.currentTimeMillis()
        return when (random.nextInt(8)) {
            0 -> word() + "." + word() + "." + word() + "." + word() + extension
            1 -> word() + "_" + date + "_" + alphanumeric(4) + extension
            2 -> word() + "_" + word() + "_" + word() + "_" + ts + extension
            3 -> word() + "-" + word() + "-" + word() + "-" + alphanumeric(4) + extension
            4 -> date + "_" + word() + "_" + word() + "_" + word() + extension
            5 -> word() + "." + word() + "." + word() + "." + alphanumeric(4) + extension
            6 -> word() + "_" + ts + "_" + alphanumeric(4) + extension
            else -> word() + "_" + ts + "_" + word() + extension
        }
    }

    private fun word(): String = WORDS[random.nextInt(WORDS.size)]

    private fun alphanumeric(length: Int): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        return String(CharArray(length) { chars[random.nextInt(chars.length)] })
    }
}
