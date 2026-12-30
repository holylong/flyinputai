# 离线词典

`app/src/main/assets/dict/` 下的三个文件直接打包。构建 Android 应用时不需要 Python，也不会下载词库。应用内的「关于与隐私 → 词典来源与许可」显示 `app/src/main/assets/dictionary-notices.txt` 的声明。

## 重建

在项目根目录使用 Python 3.12：

```sh
python3 -m venv .venv
.venv/bin/pip install jieba==0.42.1 pypinyin==0.55.0
mkdir -p tools/data
curl -fL https://deb.debian.org/debian/pool/main/s/scowl/scowl_2020.12.07.orig.tar.gz -o tools/data/scowl_2020.12.07.orig.tar.gz
.venv/bin/python tools/build_dict.py
./gradlew :app:testDebugUnitTest :desktop:test
```

## 中文词库

`dict.bin` 包含 368,277 个不同的条目，单字 26,703 个，多字词 341,574 个。Android 与桌面端共用词典，客户端与 FID3 资源需一起更新。用户的学习档案使用独立格式，升级词库不需要删除档案。

- 使用 jieba 0.42.1 自带 `dict.txt`（SHA-256 `7197c3211ddd98962b036cdf40324d1ea2bfaa12bd028e68faa70111a88e12a8`），保留有读音、全拼在 48 个字母内的中文词条，取消旧版的词频、字数和总量截断。
- 用 pypinyin 0.55.0 的单字和词组读音数据补缺。构建时校验 GB 2312 的 6,763 个汉字全部可查。单字保留多音，词组按词义读音生成，避免把每个字的所有读音交叉组合。
- 在 [common-words.txt](common-words.txt) 维护生活、办公、输入法和技术等场景的 1,123 个常用条目。每行开头的整数指定最低权重，后续词条以空格分隔。用 `命令行=ming'ling'hang` 校订读音，用逗号分隔多个有效读音。重复词合并后取最高权重。
- FID3 用连续字节区保存字词和读音，构建时写入全拼、简拼、九键三个有序索引。匹配范围超过 96 项的前缀预先按词频筛选，避免补全候选被字母顺序截断。精确匹配仍可翻页查看全部结果。具体二进制布局见 [build_dict.py](build_dict.py)。

## 联想与英文

- `bigram.bin` (FIB1)：将 jieba 复合词拆分成已知词对，按词频排序，用 `associations.txt` 补充日常搭配。每行首词为上文，其后为按优先级排列的候选。每个上文最多输出 8 项。个人学习数据仅在运行时参与排序，不用于构建。
- `en.bin` (FIE1)：SCOWL 2020.12.07 的 english-words 和 american-words，等级 10、20；仅保留小写 ASCII 词，按常用词、等级及长度排序。构建脚本按 Debian 的 `scowl_2020.12.07-2.dsc` 校验源压缩包。完整 Copyright 声明随包分发。

不再使用原英文 Google 词表和来源不完整的标题语料。更换数据、依赖或用于对外商业发行前，需复核上游原始语料（包括多音词读音数据）的权利链与署名义务，并同步更新随包声明；项目级开源许可不等同于对所有上游数据的权利保证。
