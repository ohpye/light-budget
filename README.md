# Budget for the Light Phone III

A monthly budget for the [Light Phone III](https://www.thelightphone.com), where you plan all of your income before the month begins.

No account, no ads, no tracking. Everything stays on your phone. It goes online only if you choose to email a summary, and then
only to send it through your own Gmail.

> **This is an early version.** It works, but few people have used it yet. Keep your own record of anything important.

| | |
| :---: | :---: |
| <img src="docs/images/start.png" width="320" alt="A month with no budget yet, and a button to start one"> | <img src="docs/images/budget.png" width="320" alt="The main screen, with income, giving and savings lines for December 2026"> |
| Start a month | Plan the whole month |
| <img src="docs/images/debt-payoff.png" width="320" alt="Example debts listed from smallest to largest, with a payoff date for each"> | <img src="docs/images/pin.png" width="320" alt="A number pad asking for a PIN"> |
| Pay off the smallest debt first (example data) | Lock it with a PIN, if you want |

## What it does

- **Monthly budget:** income, groups and lines, copied forward each month, with what is left to budget at the top
- **Transactions:** add them by hand, split them between lines, or import a CSV file from your bank
  and go through them one at a time
- **Funds:** save up over several months toward a goal
- **Debt payoff:** balances that go down as you pay, smallest first, with an estimated debt-free date
- **Bill reminders** the day before, and a **paycheck plan** showing which bills each payday covers
- **Reports** by group and by month
- **Sharing:** a week or a month's plan by QR code, email or file
- **PIN lock**, if you want one

It doesn't connect to your bank.

## Install it

You need a Light Phone III on LightOS 610 or later, a computer and a USB cable.

1. Download the `.apk` file from [Releases](../../releases).
2. Turn on developer mode at [dashboard.thelightphone.com](https://dashboard.thelightphone.com): Settings > Account > Developer Account.
3. On the phone, set Settings > Developer > Allowed tools to **All tools**. Without this it installs but doesn't appear.
4. Plug the phone in, install [adb](https://developer.android.com/tools/releases/platform-tools), and run:
   ```
   adb install -r Budget-1.8.0.apk
   ```
5. Find Budget in the menu. If you use folders, look in Settings > Toolbox.

**Before you install:** "All tools" turns off Light's checks on what can run on your phone. This file is also signed with Light's
public test key, not a private one, so only install copies from this page.

To update, install the new version the same way. Your budget stays. Don't uninstall first, because that erases it.

## Using it

**Bank files.** Download a CSV from your bank. On the phone, start a budget for the months you want, then open Settings > Developer >
Tool Manager. In your computer's browser choose Budget > Bank files and upload it. Rows already imported are skipped, and a row that
matches something you typed in (same amount, within 5 days) is joined to it. The file is deleted from the phone once it is read.

**New transactions.** Tap New transactions on the main screen to go through them one at a time. Each shows the line you used last for
that merchant, then all your lines with what is left on them. Tap a line and the next one appears. You can also skip, split, delete
or undo.

**Debt payoff.** Menu > Debt payoff > Add a debt, then enter what you owe. Each payment you track brings the balance down. The
smallest debt gets everything above the minimums, and when it is done its payment moves to the next. Balances don't grow with
interest by themselves, so correct them from your statements. Interest rates are used only to estimate payoff dates.

**Sharing.** Menu > Share a week, or Share a month's plan, then SHARE. Neither says where you spent money. A long plan makes a fine
code, so hold the other phone close and steady.

**Email.** This needs a Google [app password](https://myaccount.google.com/apppasswords), which needs 2-Step Verification. An app
password can do more than send: anyone who had it could read your mail. Budget keeps it encrypted on the phone, outside the folder
that Tool Manager and backups can see, and gives it only to smtp.gmail.com over a verified connection. If you lose the phone, delete
the app password in your Google account.

**PIN lock.** It keeps out someone holding the phone. It doesn't encrypt the budget files, which can still be copied through Tool
Manager. A forgotten PIN can't be reset. To get back in, download everything in Budget > Budget data in Tool Manager, uninstall and
reinstall Budget, then upload the files again.

**Backups.** There is one file per month under Budget > Budget data in Tool Manager. For automatic backups, turn on Budget in the
phone's Settings > Backups > Sources. It is off until you do.

## Build it yourself

Needs JDK 17 and the Android SDK.

```
./gradlew -DlightSdk.toolOnly=true :tool:testDebugUnitTest :tool:assembleDebug
```

The file is written to `tool/build/outputs/apk/debug`. GitHub also builds every change: see the Actions tab.

Everything specific to Budget is in `tool/`. The rest is [Light's SDK](https://github.com/lightphone/light-sdk) 0.4.2, which matches
LightOS 610.

| File | What it does |
| --- | --- |
| `Model.kt` | Budget, lines, funds and the sums |
| `BudgetRepo.kt` | Saving, importing, exporting, suggestions |
| `BankCsv.kt` | Reading bank CSV files |
| `Payoff.kt` | Debt balances and the payoff plan |
| `Plans.kt` | Paycheck plan, reminders, monthly totals |
| `WeekSummary.kt`, `MonthPlan.kt` | What gets shared |
| `Mail.kt` | Sending through Gmail, and keeping its password safe |
| `PinLock.kt` | The PIN lock |
| `*Screens.kt`, `*Screen.kt`, `Ui.kt` | The screens |
| `App.kt` | Connects to LightOS: reminders, Tool Manager |

## Found a problem?

Open an issue and say what you tapped and what happened. **Issues are public,** so leave out real amounts, account details and bank
files, and check screenshots for them.

## License

MIT, like the SDK it is built on. See [LICENSE](LICENSE). Not affiliated with Light, and not financial advice.
