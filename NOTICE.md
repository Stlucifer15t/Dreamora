# Third-party notices

## Novery (GPL-3.0)

The For You recommendation engine in `core/src/main/java/my/dreamora/core/foryou/recommendation/`
is derived from Novery by 1Finn2me, <https://github.com/1Finn2me/Novery>, licensed under
the GNU General Public License v3.0. The files are modified for Dreamora: packages were
renamed, and the novel type is replaced with Dreamora's own types. The recommendation
managers in `data/src/main/java/my/dreamora/data/recommendation/` (budget, filters, author
and tag preferences, discovery pool, tag enhancement, and the rail engine) are derived from
Novery's `recommendation/` package and adapted to this app's library, catalog and database.
Each file carries the same notice.

The full licence text is in `LICENSE`. Dreamora is distributed under the same licence.

## Supertonic (MIT code, OpenRAIL-M models)

Dreamora's ONNX inference pipeline adapts the [Supertonic examples](https://github.com/supertone-oss-archive/supertonic).
The [Supertonic 2 models](https://huggingface.co/supertone-oss-archive/supertonic-2) and
[Supertonic 3 models](https://huggingface.co/supertone-oss-archive/supertonic-3) are downloaded by the app
when requested and retain their respective model licenses.

MIT License

Copyright (c) 2025 Supertone Inc.

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
