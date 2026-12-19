# SABERA Creator

スマートグラス「SABERA」で動くものを、**ことばで頼むと AI（Claude）が作ってくれる**スマホアプリです。Android と iOS で動きます。

「タップした回数をグラスに出したい」のように頼むと、Claude がグラス用のプログラム（プラグイン。HTML と JavaScript で書かれた小さなアプリ）を作ります。できたものは、そのままグラスで使えます。

jig.jp・Anthropic 公式のものではありません。

## 何ができるか

- スマホで文を書いて頼むと、Claude がプラグインを作る。あとから「ここを直して」と頼める
- グラスのマイクに話して頼む（声を文字にするのに Speechmatics を使う）
- 直すたびに版が残り、前の版に戻せる。プラグインの名前を変えられる
- 作ったプラグインを、スマホからもグラスからも起動できる
- ウェブページの URL を登録して、プラグインとして使う
- プラグインを zip にして人に渡す・受け取る（Android だけ）
- スマホとグラスは同じ場面を映す（片方で一覧・プラグインごとの画面・新しく作る画面に移ると、もう片方も移る）
- Claude のモデル（Opus / Sonnet / Haiku）と、すべてのプラグインに共通の指示を選べる

## 必要なもの

- SABERA のグラス
- Android 12 以上、または iOS 18.2 以上のスマホ
- Claude の API キー（https://platform.claude.com/ ）。使った分だけ利用料がかかります
- 声で頼む場合は、Speechmatics の API キー（https://www.speechmatics.com/ ）

キーはこのリポジトリに入っていません。アプリをはじめて開くと、キーを入れる画面が出ます。入れたキーはその端末の中だけに保存されます。

## 取り方とビルド

sabase と sabase-plugin-maker を git submodule で使っているので、`--recursive` を付けて取ります。

```sh
git clone --recursive https://github.com/takashicompany/sabera-creator.git
cd sabera-creator
```

Android（JDK 21 と Android SDK が要ります）:

```sh
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/ に APK ができる
./gradlew :shared:testDebugUnitTest
```

iOS: `iosApp/Launcher.xcodeproj` を Xcode で開き、Signing & Capabilities の Team に自分のチームを選んでからビルドします（チームは空にしてあります）。Kotlin の部分は Xcode のビルドの中で Gradle が作ります。

自分のキーをアプリに入れてビルドしたい場合は、`secrets.properties.example` を `secrets.properties` にコピーし、キーを書いたファイルの場所を書きます。そうして作ったアプリにはキーがそのまま入るので、人に配らないでください。`secrets.properties` はコミットされません。

## しくみ

- sabase（https://github.com/takashicompany/sabase ）: HTML と JavaScript で書いたページから SABERA のグラスを操作できるようにするライブラリ
- sabase-plugin-maker（https://github.com/takashicompany/sabase-plugin-maker ）: ことばで頼むと Claude がプラグインを作る機能のライブラリ

このアプリは、この 2 つの上に画面とグラスの表示を載せたものです。画面は Compose Multiplatform で Android と iOS に共通です。

## ライセンス

MIT（LICENSE）。

一部の設定（Gradle・Xcode・Android のマニフェストなど）は、株式会社jig.jp の Sabera App SDK Samples（Apache License 2.0）をもとにしています。詳しくは NOTICE を見てください。SABERA の SDK 本体はこのリポジトリに含まれず、SDK の利用規約に従います。
