import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { A, Code, Fact, LegalPage, List, Mail, Table, type LegalSection } from "@/components/site/legal";
import { hostConfig } from "@/lib/hosts";
import { LEGAL } from "@/lib/legal";

export const metadata: Metadata = { title: "Privacy Policy", description: "What BunnyNexus stores about you, why, for how long, and how to get or delete it." };

const HEAD: [string, string, string] = ["What", "Why", "How long"];

function sections(account: string): LegalSection[] {
  return [
    {
      id: "who",
      title: "Who runs BunnyNexus",
      body: (
        <>
          <p>
            BunnyNexus is a Discord bot and this website. It is run by <Fact>{LEGAL.operator}</Fact>, an individual in Egypt, who decides how your data is used (the data controller). Contact: <Mail />.
          </p>
          <p>This policy covers the bot and the website. Discord itself is covered by Discord’s own privacy policy.</p>
        </>
      ),
    },
    {
      id: "bot",
      title: "What the bot stores",
      body: (
        <>
          <Table
            label="Data the bot stores"
            head={HEAD}
            rows={[
              ["Free-game DMs: your Discord ID, the game types you chose, when you started, and how many DMs you got today", "To send the DMs you asked for", "Until you unsubscribe or delete your data"],
              ["Each free-game DM: your Discord ID, the game, whether it was sent, and its Discord message ID", "To send it once, and to edit it when the offer ends", "About 90 days after it is finished"],
              ["Server settings: server, channel and role IDs, what is turned on, and the Discord ID of the person who last changed it", "To post where the server asked, and to show who set it up", "Until the setting is changed or removed, or the bot leaves the server"],
              ["Posts in servers: server, channel and message IDs", "To avoid posting twice, and to edit posts when offers end", "About 90 days after they are finished, or until the bot leaves the server"],
              ["A notice about broken alerts: the Discord ID of the admin who was told", "To warn a server once when its alerts can’t be posted", "About 90 days, or until the bot leaves the server"],
              ["BunnyNexus messages you saw: your Discord ID, which ones, how often, and when", "To show one at most every 3 days, and each at most 3 times", "Until you delete your data"],
              ["Old study timer data: your Discord ID, courses, grades, study time, sessions and past semesters", "It was used for the study timer, which is no longer public", "Until you delete it, or until we delete it after telling the people affected"],
              ["The bot owner’s review decisions and announcements: the owner’s Discord ID", "To run the bot", "About 90 days after they are finished, or until anonymised"],
            ]}
          />
          <p>When the bot is removed from a server, that server’s records are deleted. If the bot was offline at that moment, they are deleted after the server has been missing for 7 days in a row.</p>
          <p>The bot also keeps some things in memory only, such as command cooldowns. They are gone within about two hours or when the bot restarts.</p>
        </>
      ),
    },
    {
      id: "website",
      title: "What the website stores",
      body: (
        <>
          <p>You don’t need to log in to see free games and deals. If you log in with Discord:</p>
          <Table
            label="Data the website stores"
            head={HEAD}
            rows={[
              ["Your login: Discord ID, name, avatar link, and the servers you manage with their names, icons and your permission there", "To keep you logged in and list your servers", "7 days, or 3 days without a visit, or until you log out"],
              ["Changes you make to a server: your Discord ID and name, what changed, and when", "So the server’s admins can see who changed what", "180 days, or until the bot leaves the server"],
              ["Page counts: how often each page was opened, how many clicks, and whether a visit came from Discord or Top.gg. No IDs and no IP addresses", "To see which pages are used", "400 days"],
              ["Your IP address, in memory only", "To limit how many requests one visitor can make", "10 minutes after your last request"],
              ["Resized copies of avatars and server icons shown on the website", "To load pictures through our server", "Refreshed after an hour; a copy can stay on the server until the website is redeployed"],
            ]}
          />
          <p>The login asks Discord only for your basic profile and your server list. The website never sees your Discord password or email address. Discord’s access token is used once to read your profile and server list, and is not stored.</p>
        </>
      ),
    },
    {
      id: "not-collected",
      title: "What isn’t collected",
      body: (
        <>
          <List
            items={[
              "Email addresses, phone numbers or payment details",
              "The messages people write in servers, apart from messages that mention the bot (see Commands and mentions)",
              "Member lists, presence, or voice activity",
              "Location. The website has no analytics service, advertising or tracking across sites",
            ]}
          />
          <p>If you write to us by email, we have your email address and what you wrote, only to answer you.</p>
        </>
      ),
    },
    {
      id: "commands",
      title: "Commands and mentions",
      body: (
        <>
          <p>
            When you use a command, Discord sends the bot your Discord ID, name, the server and channel, and what you typed. The bot uses it to answer. Discord also sends the bot messages in channels it can see, but without their text unless the message mentions the bot. The bot reads a mention to find the command, and doesn’t store it.
          </p>
          <p>Moderation commands send the reason you type to Discord’s audit log and show it in the confirmation. The bot doesn’t store it.</p>
        </>
      ),
    },
    {
      id: "why",
      title: "Legal bases",
      body: (
        <>
          <List
            items={[
              "Your consent: free-game DMs. Unsubscribe at any time; this doesn’t affect what happened before.",
              "Providing what you asked for: commands, server settings, and your website login.",
              "Legitimate interests: security and abuse limits, showing a server’s admins who changed its settings, avoiding duplicate posts, anonymous page counts, and telling people about BunnyNexus features. You can object (see Your rights).",
              "Legal duties, when a law requires something to be kept or disclosed.",
            ]}
          />
          <p>Where the law that applies to you requires consent for something in this list, that thing relies on your consent.</p>
        </>
      ),
    },
    {
      id: "sharing",
      title: "Hosting and who receives data",
      body: (
        <>
          <List
            items={[
              "MongoDB Atlas (database): on AWS in Frankfurt, Germany.",
              "Railway: runs the bot in the western United States.",
              <>
                Railway: will run the website in <Fact>{LEGAL.websiteRegion}</Fact>. Railway sees visitors’ IP addresses to deliver the site.
              </>,
              "Discord: everything the bot posts or sends, and your login.",
              "Google (Gmail): emails you send us.",
              "People in your server: what the bot posts there. Members with Manage Server can also see who changed its settings on the website.",
              "The operator, from Egypt, to run and fix the service.",
              "Authorities, when a law requires it.",
            ]}
          />
          <p>Your data is not sold, is not given to advertisers or data brokers, and is not used to train AI. No part of the bot or website sends it to an AI service.</p>
        </>
      ),
    },
    {
      id: "transfers",
      title: "International transfers",
      body: (
        <p>
          Data is stored in Germany, processed in the United States, and can be read by the operator in Egypt. Privacy laws differ between these countries. Some laws require safeguards for such transfers. Email us to ask what applies to yours.
        </p>
      ),
    },
    {
      id: "images",
      title: "Game pictures and links",
      body: (
        <>
          <p>Game pictures, avatars and server icons on this website come from stores and Discord, but they are loaded through our server, so those companies don’t see your IP address. In Discord, pictures are loaded by Discord.</p>
          <p>When you follow a link to a store, Discord or Top.gg, that site sees your visit and its own policy applies.</p>
        </>
      ),
    },
    {
      id: "cookies",
      title: "Cookies and browser storage",
      body: (
        <>
          <Table
            label="Cookies and browser storage"
            head={HEAD}
            rows={[
              ["Cookie __Host-bn_session", "Keeps you logged in on the dashboard", "7 days, or until you log out"],
              ["Cookie __Host-bn_login", "Protects the login while you are at Discord", "10 minutes"],
              ["Local storage: theme", "Remembers light or dark, if you switch it", "Until you clear it"],
              ["Local storage: logged-in hint", "Shows My Servers instead of Log in on the public pages", "Until you log out or clear it"],
              ["Session storage: unsaved settings", "Keeps what you typed while you log in again", "15 minutes, or until the tab is closed"],
              ["Offline page, kept by a service worker", "Shows a page when you have no connection. It stores no personal data", "Until you clear it"],
            ]}
          />
          <p>All of these are needed for something you asked for. There are no advertising or analytics cookies.</p>
        </>
      ),
    },
    {
      id: "promo",
      title: "Messages about BunnyNexus",
      body: (
        <>
          <p>The bot sometimes adds a short note about its own features to a free-game post or a private reply. These are not third-party ads, and they are not chosen from what you do, apart from not repeating ones you have seen and skipping features your server already uses.</p>
          <List
            items={[
              <>
                In a server: a member with Manage Server can turn update posts off with the button on them, or in <Code>/free-games setup</Code>.
              </>,
              "In private replies: at most one every 3 days, and each at most 3 times. There is no switch for these yet; email us to object.",
              <>
                Free-game DMs: turn them off with <Code>/free-games dms</Code>.
              </>,
            ]}
          />
        </>
      ),
    },
    {
      id: "security",
      title: "Security",
      body: (
        <>
          <p>
            The database encrypts stored data, and connections to it are encrypted (TLS). It is protected by a username and password. Login tokens are stored only as hashes. Calls between the website and the bot are signed. The website is served over HTTPS. No system is completely secure.
          </p>
          <p>
            Server logs hold technical events and errors, and sometimes server, channel or user IDs. Railway keeps them for 7 days. Error logs leave out message text. Backups: <Fact>{LEGAL.backups}</Fact>.
          </p>
        </>
      ),
    },
    {
      id: "incidents",
      title: "If something goes wrong",
      body: <p>If someone gets access to personal data without permission, we act to stop it, tell Discord, and tell the people affected and the authorities where the law requires it.</p>,
    },
    {
      id: "rights",
      title: "Your rights",
      body: (
        <>
          <p>Depending on where you live, you can ask to see, correct, download or delete your data, to object to or limit its use, and to withdraw consent.</p>
          <List
            items={[
              <>
                See, download or delete it yourself: log in and open <A href={account}>Account</A>.
              </>,
              <>
                Without logging in: email <Mail />. We first confirm that the Discord account is yours. Please don’t send identity documents.
              </>,
              "Correct it: change it in Discord or with the command that set it, or email us.",
            ]}
          />
          <p>Deleting removes your DM subscription and its records, old study timer data, the record of BunnyNexus messages you saw, and your logins. Settings you changed in a server stay, with your ID and name replaced by “Deleted user”. Messages already posted in Discord stay there. Deleted data can remain in logs until they expire, in the picture copies described above, and in backups if there are any.</p>
          <p>We answer within one month, or sooner where the law says so. You can also complain to the data protection authority where you live, or in Egypt to the Personal Data Protection Center.</p>
        </>
      ),
    },
    {
      id: "age",
      title: "Age",
      body: <p>BunnyNexus is for people who are at least 13, or Discord’s minimum age in their country if that is higher. If you believe a younger child’s data is stored, email us and it will be deleted.</p>,
    },
    {
      id: "timers",
      title: "Study timers",
      body: <p>Study timers are no longer public. If you used them, you can download or delete your old data in Account, or by email.</p>,
    },
    {
      id: "changes",
      title: "Changes",
      body: <p>When this policy changes, its version and date at the top change. Important changes are also announced on the website or in the support server before they apply.</p>,
    },
  ];
}

export default function Privacy() {
  if (!hostConfig().legal) notFound();
  return <LegalPage title="Privacy Policy" sections={sections(`${hostConfig().dashboardUrl.origin}/account`)} />;
}
