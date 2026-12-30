# How to set up Kaggle

[На русском](kaggle.ru.md) · [About the app](../README.md)

Kaggle is a website by Google that lends powerful computers for free. Tiny Voca Voice Creator uses them to make your
voice. You set it up once. Kaggle sometimes changes its pages, so a button may have a slightly different name.

## 1. Create an account

1. Open [kaggle.com](https://www.kaggle.com) and press **Register**.
2. Sign up with Google or with an email address.
3. Choose a name. It is public, so you do not have to use your real one.

## 2. Confirm your phone number

**Do not skip this step.** Without it Kaggle gives the app's scripts no internet, and no voice can be made.

1. Open [kaggle.com/settings](https://www.kaggle.com/settings).
2. Find **Phone Verification** and follow the steps there.
3. Enter the code from the text message.

If no code comes, turn off your VPN and try again later. Kaggle may ask you to prove that you are not a robot. If a screen
reader cannot get past that, ask somebody you trust for help.

## 3. Get a token

A token is a long password that lets the app use your Kaggle account.

1. In the app, open **Settings**, press **Kaggle token**, then **Get a token on kaggle.com**. This opens the Kaggle settings.
2. Find the part about the **API** and press **Generate New Token**.
3. Give it any name, for example "voice creator", and confirm.
4. Copy the token at once: Kaggle shows it only once. It begins with **KGAT_**.
5. Go back to the app, paste the token and press **Save**.

Do not use **Create Legacy API Key**: the app needs the new kind of token.

**Never send your token to anybody**, not even to the developer of this app. Whoever has it can use your account. If someone has
seen it, delete it in the Kaggle settings and make a new one.

## 4. Check that it works

Open the **Kaggle** page in the app. It should show your account name and how many GPU hours you have left this week. If it says
that Kaggle did not accept the token, copy the token again, without spaces.

## GPU hours

* A GPU is the part of the computer that makes the voices. Kaggle usually gives 30 hours of it a week, for free. The app shows
  how many you have left and when they are renewed.
* Test sentences use a few minutes, 5 hours of long recordings about one hour, and a training about 1 to 5 hours.
* Look at the hours left before you start a training. If they run out, Kaggle stops and the work may be lost.
* One script can run for up to 12 hours.

## Stop or delete something

1. Open [kaggle.com](https://www.kaggle.com) and go to **Your Work**. Everything the app made has a name that begins with "voice-creator".
2. To stop a running script, open it and cancel its run.
3. To remove recordings, delete the datasets and the scripts there. First save the finished voice in the app: earlier steps
   and long recordings exist only on Kaggle.
