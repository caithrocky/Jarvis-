package com.example.plugins

import java.util.Locale

object PluginCatalog {

    private fun p(
        id: String,
        name: String,
        cat: PluginCategory,
        desc: String,
        caps: List<String>,
        triggers: List<String> = emptyList(),
        auth: PluginAuthType = PluginAuthType.API_TOKEN,
        docs: String = "https://integrate.api.nvidia.com",
        endpoint: String = "",
        read: Boolean = true,
        write: Boolean = true,
        mode: PluginConnectionMode = when (auth) {
            PluginAuthType.OAUTH_BEARER -> PluginConnectionMode.OAUTH_WEB
            PluginAuthType.WEBHOOK_URL,
            PluginAuthType.API_ENDPOINT_AND_KEY -> PluginConnectionMode.CUSTOM_ENDPOINT
            else -> PluginConnectionMode.TOKEN_OR_KEY
        },
        packages: List<String> = emptyList()
    ) = PluginDefinition(
        id = id,
        name = name,
        category = cat,
        description = desc,
        capabilities = caps,
        triggerKeywords = triggers,
        authType = auth,
        docsUrl = docs,
        defaultEndpointUrl = endpoint,
        supportsRead = read,
        supportsWrite = write,
        connectionMode = mode,
        companionPackages = packages
    )

    private fun batch(
        cat: PluginCategory,
        auth: PluginAuthType,
        docs: String,
        specs: List<Triple<String, String, String>>
    ): List<PluginDefinition> = specs.map { (id, name, desc) ->
        PluginDefinition(
            id = id,
            name = name,
            category = cat,
            description = desc,
            capabilities = listOf("Query $name", "Automate $name actions"),
            triggerKeywords = listOf(name.lowercase(Locale.US), id.replace('_', ' ')),
            authType = auth,
            docsUrl = docs
        )
    }

    val builtInPlugins: List<PluginDefinition> = buildList {
        // 1. Google Workspace & Email (22)
        add(p("gmail", "Gmail", PluginCategory.GOOGLE_WORKSPACE,
            "Read unread emails, summarize threads & reply on your behalf",
            listOf("Read inbox updates", "Summarize unread threads", "Draft & send replies"),
            listOf("gmail", "my email", "my emails", "unread mail", "check inbox", "email from", "reply email", "reply to email", "send email"),
            PluginAuthType.OAUTH_BEARER, "https://developers.google.com/oauthplayground", "https://gmail.googleapis.com/gmail/v1/users/me",
            packages = listOf("com.google.android.gm")))
        add(p("google_calendar", "Google Calendar", PluginCategory.GOOGLE_WORKSPACE,
            "Inspect schedule, upcoming meetings, reminders & create events",
            listOf("List events", "Create calendar invites", "Check free slots"),
            listOf("google calendar", "my schedule", "my meetings", "upcoming events", "calendar event"),
            PluginAuthType.OAUTH_BEARER, "https://developers.google.com/oauthplayground", "https://www.googleapis.com/calendar/v3",
            packages = listOf("com.google.android.calendar")))
        add(p("google_drive", "Google Drive", PluginCategory.GOOGLE_WORKSPACE,
            "Search Drive files, folders & summarize cloud documents",
            listOf("Search Drive files", "List recent docs", "Share permissions"),
            listOf("google drive", "my drive", "drive files", "drive folder"),
            PluginAuthType.OAUTH_BEARER, "https://developers.google.com/oauthplayground", "https://www.googleapis.com/drive/v3",
            packages = listOf("com.google.android.apps.docs")))
        add(p("google_docs", "Google Docs", PluginCategory.GOOGLE_WORKSPACE,
            "Read, draft & append notes to Google Docs",
            listOf("Read Docs", "Append text", "Summarize documents"),
            listOf("google docs", "google doc"),
            PluginAuthType.OAUTH_BEARER, "https://developers.google.com/oauthplayground", "https://docs.googleapis.com/v1",
            packages = listOf("com.google.android.apps.docs.editors.docs")))
        add(p("google_sheets", "Google Sheets", PluginCategory.GOOGLE_WORKSPACE,
            "Read rows, update cells & append AI logs to spreadsheets",
            listOf("Read ranges", "Append spreadsheet rows"),
            listOf("google sheets", "spreadsheet", "sheet rows"),
            PluginAuthType.OAUTH_BEARER, "https://developers.google.com/oauthplayground", "https://sheets.googleapis.com/v4"))
        add(p("google_contacts", "Google Contacts", PluginCategory.GOOGLE_WORKSPACE,
            "Look up email addresses, phone numbers & contact notes",
            listOf("Search contacts", "Sync contact details"),
            listOf("google contacts"),
            PluginAuthType.OAUTH_BEARER, "https://developers.google.com/oauthplayground", "https://people.googleapis.com/v1"))
        add(p("google_tasks", "Google Tasks", PluginCategory.GOOGLE_WORKSPACE,
            "Manage Google to-do lists, due dates & task completions",
            listOf("List tasks", "Create & complete tasks"),
            listOf("google tasks"),
            PluginAuthType.OAUTH_BEARER, "https://developers.google.com/oauthplayground", "https://tasks.googleapis.com/tasks/v1"))
        add(p("outlook", "Microsoft Outlook / 365", PluginCategory.GOOGLE_WORKSPACE,
            "Read Outlook inbox, calendar invites & send replies",
            listOf("Read Outlook mail", "Manage 365 calendar", "Reply emails"),
            listOf("outlook", "office 365", "microsoft mail", "hotmail"),
            PluginAuthType.OAUTH_BEARER, "https://portal.azure.com", "https://graph.microsoft.com/v1.0/me"))
        addAll(batch(PluginCategory.GOOGLE_WORKSPACE, PluginAuthType.API_TOKEN, "https://developers.google.com", listOf(
            Triple("google_slides", "Google Slides", "Inspect & outline Google Slides presentations"),
            Triple("google_keep", "Google Keep", "Capture quick synced notes & checklists"),
            Triple("google_photos", "Google Photos", "Search albums & photo metadata"),
            Triple("google_meet", "Google Meet", "Create & inspect Meet links"),
            Triple("google_forms", "Google Forms", "Read Google Forms responses & summaries"),
            Triple("youtube_studio", "YouTube Data & Studio", "Check channel stats, uploads & comments"),
            Triple("yahoo_mail", "Yahoo Mail", "Access Yahoo inbox threads & updates"),
            Triple("proton_mail", "Proton Mail Bridge", "Privacy-first encrypted email workflow"),
            Triple("icloud_mail", "iCloud Mail", "Sync Apple iCloud email updates"),
            Triple("fastmail", "Fastmail", "JMAP fast email search, read & reply"),
            Triple("zoho_mail", "Zoho Mail", "Business inbox reading & drafting"),
            Triple("resend", "Resend Email API", "Send transactional emails programmatically"),
            Triple("sendgrid", "Twilio SendGrid", "Send automated emails & campaign metrics"),
            Triple("mailgun", "Mailgun", "Automated outbound email & delivery logs")
        )))

        // 2. Code & DevOps (28)
        add(p("github", "GitHub", PluginCategory.DEVOPS_CODE,
            "Inspect repos, commits, notifications, PRs, Actions & open/comment issues",
            listOf("Read repos & commits", "Check GitHub notifications", "Create issues & PR comments"),
            listOf("github", "my repo", "my repos", "pull request", "github issue", "github notification", "commit history", "workflow status"),
            PluginAuthType.API_TOKEN, "https://github.com/settings/tokens", "https://api.github.com",
            packages = listOf("com.github.android")))
        add(p("gitlab", "GitLab", PluginCategory.DEVOPS_CODE,
            "Check GitLab repos, merge requests, pipelines & issues",
            listOf("List projects", "Pipeline status", "Create issues"),
            listOf("gitlab"), PluginAuthType.API_TOKEN, "https://gitlab.com/-/user_settings/personal_access_tokens", "https://gitlab.com/api/v4"))
        add(p("linear", "Linear", PluginCategory.DEVOPS_CODE,
            "Track engineering issues, sprints & cycles",
            listOf("List assigned issues", "Create Linear ticket"),
            listOf("linear issue", "linear ticket", "my linear"),
            PluginAuthType.API_TOKEN, "https://linear.app/settings/api", "https://api.linear.app/graphql"))
        addAll(batch(PluginCategory.DEVOPS_CODE, PluginAuthType.API_TOKEN, "https://github.com/settings/tokens", listOf(
            Triple("bitbucket", "Bitbucket", "Repositories, commits & pull requests"),
            Triple("jira", "Atlassian Jira", "Inspect Jira boards, tickets & transitions"),
            Triple("vercel", "Vercel", "Check deployments, build logs & domains"),
            Triple("netlify", "Netlify", "Monitor site deploys & edge functions"),
            Triple("cloudflare", "Cloudflare", "DNS, Workers, Analytics & firewall metrics"),
            Triple("supabase", "Supabase", "Query Postgres tables, auth users & edge functions"),
            Triple("firebase_console", "Firebase", "Inspect Firestore, Auth, Crashlytics & App Check"),
            Triple("aws", "Amazon AWS", "Lambda, S3, CloudWatch & EC2 status API"),
            Triple("google_cloud", "Google Cloud (GCP)", "Cloud Run, logs, billing & AI APIs"),
            Triple("azure", "Microsoft Azure", "Azure resources, pipelines & App Service"),
            Triple("docker_hub", "Docker Hub", "Inspect container tags, images & builds"),
            Triple("kubernetes", "Kubernetes Cluster API", "Check pods, deployments & cluster logs"),
            Triple("sentry", "Sentry Error Tracking", "Inspect live crash alerts & stack traces"),
            Triple("datadog", "Datadog", "Monitor APM metrics, alerts & server health"),
            Triple("grafana", "Grafana", "Dashboards, alerts & Prometheus queries"),
            Triple("postman", "Postman API", "Run collections & workspace environments"),
            Triple("huggingface", "Hugging Face", "Browse models, datasets, Spaces & Inference API"),
            Triple("render", "Render", "Deploy status & service logs"),
            Triple("railway", "Railway", "Microservice deployments & metrics"),
            Triple("fly_io", "Fly.io", "Edge machines & app logs"),
            Triple("digitalocean", "DigitalOcean", "Droplets, apps & managed databases"),
            Triple("heroku", "Heroku", "Dynos, releases & logs"),
            Triple("circleci", "CircleCI", "CI/CD pipeline builds & job status"),
            Triple("sonarqube", "SonarQube", "Code quality & security scan reports"),
            Triple("npm_registry", "npm Registry", "Package versions, stats & releases")
        )))

        // 3. Messaging & Support (18)
        add(p("slack", "Slack", PluginCategory.MESSAGING,
            "Read channel updates, DMs & post replies in Slack workspaces",
            listOf("Read Slack channels", "Post messages", "Search conversations"),
            listOf("slack"), PluginAuthType.OAUTH_BEARER, "https://api.slack.com/apps", "https://slack.com/api",
            packages = listOf("com.Slack")))
        add(p("discord", "Discord Webhook / Bot", PluginCategory.MESSAGING,
            "Read Discord server activity & post webhook/bot messages",
            listOf("Post to Discord channel", "Read guild messages"),
            listOf("discord"), PluginAuthType.WEBHOOK_URL, "https://discord.com/developers/applications",
            packages = listOf("com.discord")))
        add(p("telegram_bot", "Telegram Bot API", PluginCategory.MESSAGING,
            "Send automated Telegram bot updates, alerts & read bot updates",
            listOf("Read bot updates", "Send Telegram messages"),
            listOf("telegram bot"), PluginAuthType.BOT_TOKEN, "https://t.me/BotFather", "https://api.telegram.org",
            packages = listOf("org.telegram.messenger", "org.telegram.messenger.web")))
        addAll(batch(PluginCategory.MESSAGING, PluginAuthType.API_TOKEN, "https://developers.facebook.com", listOf(
            Triple("whatsapp_cloud", "WhatsApp Business Cloud API", "Send templates & sync official business chats"),
            Triple("ms_teams", "Microsoft Teams", "Team chats, channels & meeting messages"),
            Triple("twilio_sms", "Twilio SMS & Voice", "Automated SMS/voice notifications"),
            Triple("intercom", "Intercom", "Customer inbox conversations & tickets"),
            Triple("zendesk", "Zendesk", "Support ticket summaries & replies"),
            Triple("freshdesk", "Freshdesk", "Helpdesk queue & ticket updates"),
            Triple("crisp_chat", "Crisp Live Chat", "Website visitor support chats"),
            Triple("mattermost", "Mattermost", "Self-hosted team chat channels"),
            Triple("matrix_element", "Matrix / Element", "Encrypted federated room messaging"),
            Triple("rocketchat", "Rocket.Chat", "Team workspaces & webhooks"),
            Triple("line_messaging", "LINE Messaging", "LINE official chat replies & alerts"),
            Triple("viber_bot", "Viber Bot", "Broadcasts & automated replies"),
            Triple("pushover", "Pushover Alerts", "Instant push notifications to devices"),
            Triple("ntfy", "ntfy.sh Pub-Sub", "Lightweight custom topic notifications"),
            Triple("one_signal", "OneSignal", "App push & audience messaging")
        )))

        // 4. AI Models, Search & MCP (Instant Zero-Key + Enterprise APIs)
        add(p("wikipedia", "Wikipedia Instant Knowledge", PluginCategory.AI_AND_MCP,
            "Instant 1-tap encyclopedia & factual summaries (no API key needed)",
            listOf("Instant Wikipedia articles", "Fact verification & biographies"),
            listOf("wikipedia plugin", "wiki connector"),
            PluginAuthType.API_TOKEN, "https://en.wikipedia.org", "https://en.wikipedia.org/api/rest_v1",
            read = true, write = false, mode = PluginConnectionMode.INSTANT_PUBLIC))
        add(p("hacker_news", "Hacker News Live", PluginCategory.AI_AND_MCP,
            "Instant 1-tap top tech, startup & engineering stories (no key needed)",
            listOf("Top HN stories", "Tech launch news"),
            listOf("hacker news", "hackernews", "hn top stories"),
            PluginAuthType.API_TOKEN, "https://news.ycombinator.com", "https://hacker-news.firebaseio.com/v0",
            read = true, write = false, mode = PluginConnectionMode.INSTANT_PUBLIC))
        add(p("rest_countries", "World Countries & Timezones", PluginCategory.AI_AND_MCP,
            "Instant 1-tap country facts, capitals, currencies & languages (no key needed)",
            listOf("Country lookup", "Currencies & capitals"),
            listOf("country info", "rest countries", "country currency"),
            PluginAuthType.API_TOKEN, "https://restcountries.com", "https://restcountries.com/v3.1",
            read = true, write = false, mode = PluginConnectionMode.INSTANT_PUBLIC))
        add(p("nasa_apod", "NASA Space & APOD", PluginCategory.AI_AND_MCP,
            "Instant 1-tap NASA astronomy picture & space briefs (no key needed)",
            listOf("Astronomy picture of the day", "Space briefs"),
            listOf("nasa", "astronomy picture", "space briefing"),
            PluginAuthType.API_TOKEN, "https://api.nasa.gov", "https://api.nasa.gov/planetary/apod",
            read = true, write = false, mode = PluginConnectionMode.INSTANT_PUBLIC))
        addAll(batch(PluginCategory.AI_AND_MCP, PluginAuthType.API_ENDPOINT_AND_KEY, "https://modelcontextprotocol.io", listOf(
            Triple("mcp_server", "Model Context Protocol (MCP)", "Connect any remote HTTP/SSE MCP server tools"),
            Triple("openai_api", "OpenAI GPT", "GPT models, Assistants & Whisper/Vision APIs"),
            Triple("anthropic_claude", "Anthropic Claude", "Claude reasoning & Messages API"),
            Triple("google_gemini", "Google Gemini API", "Gemini Pro / Flash multimodal intelligence"),
            Triple("perplexity_sonar", "Perplexity Sonar", "Real-time cited web answer engine"),
            Triple("tavily_search", "Tavily AI Search", "Deep web search optimized for AI agents"),
            Triple("brave_search", "Brave Search API", "Private independent web & news index"),
            Triple("serper_google", "Serper Google Search", "Structured Google SERP & news results"),
            Triple("exa_search", "Exa Neural Search", "Semantic web research & clean page extracts"),
            Triple("wolfram_alpha", "Wolfram Alpha", "Exact math, physics, finance & symbolic answers"),
            Triple("elevenlabs", "ElevenLabs Voice AI", "Ultra-realistic custom voice cloning & speech"),
            Triple("groq_ai", "Groq LPU", "Sub-second ultra-fast LLM inference"),
            Triple("openrouter", "OpenRouter", "Access 200+ frontier models via one token"),
            Triple("together_ai", "Together AI", "Open-weights reasoning & image inference"),
            Triple("mistral_api", "Mistral AI", "Mistral Large & Codestral APIs"),
            Triple("cohere_api", "Cohere", "Enterprise RAG, embeddings & reranking"),
            Triple("replicate", "Replicate", "Run open AI image, audio & video models"),
            Triple("stability_ai", "Stability AI", "High-resolution image & design generation"),
            Triple("firecrawl", "Firecrawl Web Scraper", "Turn any website URL into clean AI Markdown"),
            Triple("apify", "Apify Actors", "Run automated web data extraction actors"),
            Triple("pinecone", "Pinecone Vector DB", "Long-term semantic vector memory index"),
            Triple("qdrant", "Qdrant Vector DB", "High-speed hybrid vector memory retrieval"),
            Triple("weaviate", "Weaviate", "Semantic knowledge graph & vector store"),
            Triple("langsmith", "LangSmith / Observability", "Trace & audit multi-step agent runs")
        )))

        // 5. Productivity & Docs (18)
        add(p("notion", "Notion", PluginCategory.PRODUCTIVITY,
            "Search Notion pages, databases & create/append structured notes",
            listOf("Search Notion workspace", "Read & add database items"),
            listOf("notion"), PluginAuthType.API_TOKEN, "https://www.notion.so/my-integrations", "https://api.notion.com/v1",
            packages = listOf("notion.id")))
        add(p("todoist", "Todoist", PluginCategory.PRODUCTIVITY,
            "Read daily tasks, projects & add/complete to-dos",
            listOf("List due tasks", "Create & complete tasks"),
            listOf("todoist"), PluginAuthType.API_TOKEN, "https://app.todoist.com/app/settings/integrations/developer", "https://api.todoist.com/rest/v2",
            packages = listOf("com.todoist")))
        addAll(batch(PluginCategory.PRODUCTIVITY, PluginAuthType.API_TOKEN, "https://www.notion.so/my-integrations", listOf(
            Triple("trello", "Trello", "Inspect boards, cards & create checklists"),
            Triple("asana", "Asana", "Tasks, milestones & team projects"),
            Triple("clickup", "ClickUp", "Spaces, lists, tasks & sprint views"),
            Triple("monday", "Monday.com", "Workboards, automations & status columns"),
            Triple("airtable", "Airtable", "Query & append structured cloud bases"),
            Triple("coda", "Coda Docs", "Interactive docs, tables & packs"),
            Triple("obsidian_sync", "Obsidian Local REST / Sync", "Read & write second-brain Markdown vault notes"),
            Triple("ticktick", "TickTick", "Daily tasks, habits & Pomodoro sync"),
            Triple("evernote", "Evernote", "Notebooks, clipped research & tags"),
            Triple("dropbox", "Dropbox", "Cloud files, shared links & backups"),
            Triple("box_cloud", "Box Cloud", "Enterprise content search & approvals"),
            Triple("onedrive", "Microsoft OneDrive", "Personal & Office 365 cloud files"),
            Triple("calendly", "Calendly", "Upcoming bookings & scheduling links"),
            Triple("zoom", "Zoom Meetings", "Create & list meetings & cloud summaries"),
            Triple("loom", "Loom", "Video summaries & shared clips"),
            Triple("figma", "Figma", "Inspect design files, comments & specs")
        )))

        // 6. Social & Creator (16)
        addAll(batch(PluginCategory.SOCIAL_CREATOR, PluginAuthType.OAUTH_BEARER, "https://developer.x.com", listOf(
            Triple("x_twitter", "X (Twitter) API", "Read timeline mentions, search & post drafts"),
            Triple("instagram_graph", "Instagram Graph API", "Creator insights, media comments & DMs"),
            Triple("linkedin_api", "LinkedIn", "Profile posts, network updates & company pages"),
            Triple("reddit_api", "Reddit API", "Subreddit feeds, inbox replies & saved posts"),
            Triple("tiktok_api", "TikTok Creator API", "Analytics, video stats & creator tools"),
            Triple("threads_api", "Meta Threads API", "Publish threads & monitor replies"),
            Triple("bluesky", "Bluesky AT Protocol", "Post, search feeds & read notifications"),
            Triple("mastodon", "Mastodon", "Federated timeline, boosts & replies"),
            Triple("facebook_pages", "Facebook Pages", "Page posts, insights & inbox"),
            Triple("pinterest", "Pinterest", "Boards, pins & visual inspiration search"),
            Triple("twitch", "Twitch", "Live stream status, chat alerts & clips"),
            Triple("medium_pub", "Medium", "Publish articles & drafts"),
            Triple("wordpress", "WordPress REST", "Draft, publish & manage blog posts"),
            Triple("ghost_cms", "Ghost CMS", "Newsletter & blog publishing API"),
            Triple("webflow", "Webflow CMS", "Manage CMS items & publish site updates"),
            Triple("patreon", "Patreon", "Creator memberships & posts")
        )))

        // 7. Finance, Crypto & Trading (20)
        addAll(batch(PluginCategory.FINANCE_TRADING, PluginAuthType.API_TOKEN, "https://app.deriv.com/account/api-token", listOf(
            Triple("deriv_api", "Deriv Trading API", "Live Deriv balance, quotes, contracts & trades"),
            Triple("binance_api", "Binance API", "Spot/futures balances, tickers & orders"),
            Triple("coinbase", "Coinbase Advanced", "Portfolio balances, prices & order execution"),
            Triple("kraken", "Kraken Pro", "Spot balances, tickers & trade history"),
            Triple("bybit", "Bybit", "Crypto derivatives, positions & order alerts"),
            Triple("okx", "OKX", "Multi-chain wallet & trading execution"),
            Triple("mt5_bridge", "MetaTrader 5 Bridge", "Forex/indices MT5 account, positions & execution"),
            Triple("alpaca_trading", "Alpaca Markets", "Commission-free stocks & ETFs API"),
            Triple("interactive_brokers", "Interactive Brokers", "Equities, FX & options client portal"),
            Triple("tradingview_webhook", "TradingView Webhook", "Trigger AI analysis or alerts on chart signals"),
            Triple("finnhub", "Finnhub Market Data", "Real-time stocks, FX & economic calendar"),
            Triple("alpha_vantage", "Alpha Vantage", "Equities, technical indicators & forex rates"),
            Triple("polygon_io", "Polygon.io", "Institutional stocks, options & crypto ticks"),
            Triple("stripe", "Stripe", "Payments, MRR, invoices & customer lookup"),
            Triple("paypal", "PayPal", "Balances, transactions & payout status"),
            Triple("wise", "Wise Multi-Currency", "FX rates & international balance checks"),
            Triple("plaid", "Plaid Banking", "Read connected bank balances & transactions"),
            Triple("quickbooks", "QuickBooks Online", "Invoices, expenses & P&L summaries"),
            Triple("xero", "Xero Accounting", "Invoices, cashflow & reconciliations")
        )))
        add(p("coingecko", "CoinGecko Crypto", PluginCategory.FINANCE_TRADING,
            "Instant 1-tap live crypto prices, market caps & trending coins (no key needed)",
            listOf("Live crypto prices", "Trending market coins"),
            listOf("coingecko", "crypto price", "bitcoin price", "trending crypto"),
            PluginAuthType.API_TOKEN, "https://www.coingecko.com", "https://api.coingecko.com/api/v3",
            read = true, write = false, mode = PluginConnectionMode.INSTANT_PUBLIC))

        // 8. Smart Home, Automation & Workflow (15)
        addAll(batch(PluginCategory.SMART_HOME_AUTO, PluginAuthType.API_ENDPOINT_AND_KEY, "https://www.home-assistant.io/docs/authentication/", listOf(
            Triple("home_assistant", "Home Assistant", "Control lights, locks, scenes & read home sensors"),
            Triple("n8n_webhook", "n8n Automation", "Trigger custom n8n workflows & receive results"),
            Triple("zapier_webhook", "Zapier Webhooks & AI Actions", "Connect ZYRAX to 7,000+ Zapier apps"),
            Triple("make_integromat", "Make (Integromat)", "Run visual multi-app scenarios via webhook"),
            Triple("ifttt_webhook", "IFTTT Webhooks", "Trigger smart home & cloud applets"),
            Triple("pipedream", "Pipedream", "Run serverless API workflows & crons"),
            Triple("philips_hue", "Philips Hue Bridge", "Scene lighting, brightness & room control"),
            Triple("smartthings", "Samsung SmartThings", "Appliances, TVs & home routines"),
            Triple("tuya_smart", "Tuya / Smart Life", "Wi-Fi switches, plugs & smart bulbs"),
            Triple("switchbot", "SwitchBot", "Curtains, bots & infrared appliances"),
            Triple("google_home_graph", "Google Home / Nest", "Thermostats, cameras & smart routines"),
            Triple("alexa_bridge", "Alexa Skills Webhook", "Trigger Alexa routines remotely"),
            Triple("mqtt_bridge", "MQTT IoT Bridge", "Publish/subscribe IoT telemetry messages"),
            Triple("homebridge", "Homebridge / HomeKit", "Local smart accessory bridge"),
            Triple("tailscale", "Tailscale Mesh VPN", "Inspect devices & private LAN endpoints")
        )))

        // 9. Commerce, Travel, News & Media (16)
        add(p("open_meteo", "Open-Meteo Weather", PluginCategory.COMMERCE_TRAVEL,
            "Instant 1-tap live weather & forecast for any city worldwide (no key needed)",
            listOf("Live city weather", "Hourly & daily forecast"),
            listOf("open-meteo", "open meteo"),
            PluginAuthType.API_TOKEN, "https://open-meteo.com", "https://api.open-meteo.com/v1/forecast",
            read = true, write = false, mode = PluginConnectionMode.INSTANT_PUBLIC))
        add(p("arxiv_scholar", "arXiv Research Papers", PluginCategory.COMMERCE_TRAVEL,
            "Instant 1-tap AI, science & finance preprints from arXiv (no key needed)",
            listOf("Search arXiv papers", "Latest AI research"),
            listOf("arxiv", "research paper", "academic papers"),
            PluginAuthType.API_TOKEN, "https://arxiv.org", "https://export.arxiv.org/api/query",
            read = true, write = false, mode = PluginConnectionMode.INSTANT_PUBLIC))
        add(p("spotify_web", "Spotify", PluginCategory.COMMERCE_TRAVEL,
            "Play tracks, control queue & search playlists via Spotify Web or Phone App",
            listOf("Play songs & playlists", "Search music"),
            listOf("spotify"),
            PluginAuthType.OAUTH_BEARER, "https://developer.spotify.com/dashboard", "https://api.spotify.com/v1",
            packages = listOf("com.spotify.music")))
        addAll(batch(PluginCategory.COMMERCE_TRAVEL, PluginAuthType.API_TOKEN, "https://openweathermap.org/api", listOf(
            Triple("openweather", "OpenWeatherMap", "Live local weather, forecasts & storm alerts"),
            Triple("weather_api", "WeatherAPI", "Hourly forecasts, air quality & astronomy"),
            Triple("apple_music_api", "Apple Music API", "Library search & curated playlists"),
            Triple("soundcloud", "SoundCloud", "Tracks, likes & mix search"),
            Triple("plex_media", "Plex Media Server", "Search movies, music & server libraries"),
            Triple("tmdb", "TMDB Movies & TV", "Trending films, cast details & ratings"),
            Triple("shopify", "Shopify Admin", "Store orders, inventory & daily revenue"),
            Triple("woocommerce", "WooCommerce", "Products, orders & customer updates"),
            Triple("amazon_sp", "Amazon Seller / Product", "Orders, price tracking & listings"),
            Triple("google_maps_places", "Google Places & Routes", "Ratings, opening hours & ETA routes"),
            Triple("uber_trips", "Uber Rides", "Ride estimates & trip receipts"),
            Triple("flightaware", "FlightAware / AviationStack", "Live flight tracking, gates & delays"),
            Triple("newsapi", "NewsAPI Live Headlines", "Global breaking news across 80,000+ sources"),
            Triple("eventbrite", "Eventbrite", "Local events, tickets & schedules")
        )))

        // 10. Custom / Unlimited Connector Templates (4)
        add(p("custom_rest_api", "Custom REST / JSON API", PluginCategory.CUSTOM,
            "Connect ANY external HTTP REST API with Bearer/API Key",
            listOf("Query any JSON endpoint", "Trigger custom HTTP actions"),
            listOf("custom api"), PluginAuthType.API_ENDPOINT_AND_KEY, "https://developer.mozilla.org/en-US/docs/Web/HTTP"))
        add(p("custom_webhook", "Custom Webhook Trigger", PluginCategory.CUSTOM,
            "Trigger ANY external webhook URL with voice commands",
            listOf("Send structured JSON webhooks"),
            listOf("custom webhook"), PluginAuthType.WEBHOOK_URL, "https://webhooks.fyi"))
        add(p("custom_graphql", "Custom GraphQL Endpoint", PluginCategory.CUSTOM,
            "Connect any GraphQL API with Bearer authorization",
            listOf("Execute GraphQL queries & mutations"),
            listOf("graphql"), PluginAuthType.API_ENDPOINT_AND_KEY, "https://graphql.org"))
        add(p("custom_oauth_service", "Custom OAuth2 Service", PluginCategory.CUSTOM,
            "Connect any OAuth2 Bearer service unlimitedly",
            listOf("Authenticated user-scoped API calls"),
            listOf("oauth service"), PluginAuthType.API_ENDPOINT_AND_KEY, "https://oauth.net/2/"))
    }

    fun search(
        allPlugins: List<PluginDefinition>,
        query: String,
        category: PluginCategory,
        connectedIds: Set<String>
    ): List<PluginDefinition> {
        val q = query.trim().lowercase(Locale.US)
        return allPlugins.filter { plugin ->
            val matchesCat = when (category) {
                PluginCategory.ALL -> true
                PluginCategory.CONNECTED -> plugin.id in connectedIds
                PluginCategory.CUSTOM -> plugin.category == PluginCategory.CUSTOM || plugin.isCustom
                else -> plugin.category == category
            }
            if (!matchesCat) return@filter false
            if (q.isEmpty()) return@filter true
            plugin.name.lowercase(Locale.US).contains(q) ||
                plugin.description.lowercase(Locale.US).contains(q) ||
                plugin.category.label.lowercase(Locale.US).contains(q) ||
                plugin.triggerKeywords.any { it.contains(q) }
        }
    }

    /**
     * Detects when a user's prompt genuinely targets an external service/plugin
     * (e.g. "check my Gmail updates", "reply to my email on Gmail", "check my GitHub repos",
     * "add task in Notion/Todoist") WITHOUT stealing general web/Wikipedia searches or UI commands.
     */
    fun detectPluginIntent(
        prompt: String,
        allPlugins: List<PluginDefinition> = builtInPlugins
    ): PluginDefinition? {
        val lower = prompt.lowercase(Locale.US).trim()
        if (lower.isBlank()) return null

        // Never intercept general Wikipedia/web knowledge questions (e.g. "what is GitHub?", "search Wikipedia for Slack")
        val isGeneralKnowledgeOrWebLookup = Regex(
            "\\b(wikipedia|wiki|google|search online|search the web|search web|on the internet|from the internet|website|what is|what are|who is|explain|define|meaning of|history of|tell me about)\\b"
        ).containsMatchIn(lower) &&
            !Regex("\\b(my gmail|my email|my emails|my inbox|my github|my repo|my repos|my slack|my notion|my todoist|my calendar|my drive|my account|on my behalf|reply to|unread)\\b")
                .containsMatchIn(lower)
        if (isGeneralKnowledgeOrWebLookup) return null

        // Do not intercept local Android app-launching commands (e.g. "open Gmail", "open GitHub")
        val explicitUiLaunchOnly = Regex("^(?:please\\s+)?(?:open|launch)\\s+(?:my\\s+)?[a-z0-9\\s]{2,20}$").matches(lower) &&
            !lower.contains("update") && !lower.contains("check") && !lower.contains("summary")
        if (explicitUiLaunchOnly) return null

        // Highest-priority explicit Gmail/email inbox & reply intent
        if (Regex("\\b(gmail|my email|my emails|my inbox|unread email|unread mail|email updates|check mail|reply.*email|reply.*gmail|send an email via gmail)\\b")
                .containsMatchIn(lower)
        ) {
            return allPlugins.firstOrNull { it.id == "gmail" }
        }

        // Highest-priority explicit GitHub repo/issue/notification intent
        if (Regex("\\b(github)\\b").containsMatchIn(lower) &&
            !lower.startsWith("search github for ") &&
            !lower.startsWith("search on github ") &&
            !lower.startsWith("open github") &&
            Regex("\\b(my|repo|repos|repository|repositories|notification|notifications|issue|issues|pull request|pr|commit|commits|workflow|actions|create|open issue|check|update|updates|connect|plugin)\\b")
                .containsMatchIn(lower)
        ) {
            return allPlugins.firstOrNull { it.id == "github" }
        }

        // Match custom plugins by exact name when paired with action/query intent
        val hasActionOrReadIntent = Regex(
            "\\b(check|read|get|fetch|show|tell me|what'?s|whats|list|summarize|summary|update|updates|reply|respond|send|post|create|add|sync|connect|trigger|run|turn on|turn off|manage)\\b"
        ).containsMatchIn(lower)
        if (!hasActionOrReadIntent) return null

        allPlugins.filter { it.isCustom }.firstOrNull { custom ->
            val nameLower = custom.name.lowercase(Locale.US)
            nameLower.length >= 3 && Regex("\\b${Regex.escape(nameLower)}\\b").containsMatchIn(lower)
        }?.let { return it }

        return allPlugins.firstOrNull { plugin ->
            plugin.triggerKeywords.any { kw ->
                kw.length >= 4 && Regex("\\b${Regex.escape(kw)}\\b").containsMatchIn(lower)
            }
        }
    }
}
