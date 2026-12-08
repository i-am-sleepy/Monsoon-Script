#!/usr/bin/env python3
"""Write the runtime list of rude words (L19, D130): app/src/main/assets/predict/rude_words.txt.

Usage (from the repo root; the argument is a folder holding the pinned inputs of wmkeyboard-data, i.e. en/en_offensive.txt.gz, en/en_full.txt.gz and bn/bn_offensive.txt.gz,
the same files and the same upstream commit that tools/pack_wm_data.py reads, see third_party/wmkeyboard-data/SOURCES.md):
    python3 -I tools/pack_rude_words.py /path/to/wmkeyboard-data/data

The dictionary packs never contain these words (D42). The keyboard also loads this list so that, with the switch "Hide rude words" on (default), words the owner typed
himself (learned) and typo fixes never offer them either. It starts from the SAME block list the packer uses (minus its EN_ALLOW / BN_ALLOW exceptions) but is much
stricter, see KEEP_COMMON below: single words only, in the form the keyboard looks words up
(`TextNorm.key`: English lower case, Bangla with the precomposed ড় ঢ় য়). One word per line, UTF-8, sorted. Rerun it whenever the upstream commit changes;
pack_wm_data.py does not call it.
"""

import hashlib
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack_wm_data as pk  # noqa: E402  (only its helpers are used, main() is not run)

OUT = os.path.join(pk.OUT_DIR, "rude_words.txt")

# The upstream list is crude: of its English words that are among the 40,000 most common ones, most are ordinary (blind, welfare, asian, teen, liberal, com,
# abc, sex, rape, idiot ...) and would wrongly hide words the owner types himself. So the runtime list keeps ONLY words that were reviewed by hand as real
# profanity, slurs or vulgar sexual slang (milder insults such as stupid / idiot / moron / loser and medical or news words stay allowed, like in D42's EN_ALLOW)...
KEEP_COMMON = set("""
shit shitty shitting shits shite shithead shitheads shithole shitload shitless shitfaced shithouse shitter shitbag dipshit horseshit chickenshit bullshit bullshitting
fuck fucking fuckin fucked fucker fuckers fucks fuckhead fuckface fuckup fook fok motherfucker motherfuckers motherfucking motherfuckin motherfuck
damn goddamn goddam goddamned goddamnit goddammit damnit dammit crap crappy
ass asses asshole assholes arse arses arsehole arseholes smartass dumbass jackass jackasses butthole
bitch bitches bitching bitchy bitchin bastard bastards sonofabitch
dick dicks dickhead dickheads dicking cock cocks cocksucker cocksuckers prick pricks
cunt cunts pussy pussies twat twats wank wanker wankers wanking bollocks bugger buggered
slut sluts slutty whore whores whoring skank skanky skanks hooker hookers
tits tit titty titties boobs boobies coochie poon chode clit
cum jizz blowjob blowjobs handjob dildo dildos boner boners horny orgy orgies shag shagged shagging
piss pissed pissing pisses
nigger niggers nigga niggas negro negroes
faggot faggots fag fags homo dyke dykes lesbo gaylord poof poofter
retard retarded retards spaz spastic midget mong tranny
spic chink chinks gook gooks kike wop dago paki coon jap japs polack chinaman honky whitey kraut squaw injun injuns hymie
douchebag puta pendejo
""".split())
# ...and, among the rarer words (not in the 40,000 most common), those that contain or start with a profanity that cannot be an ordinary word.
STEMS_ANYWHERE = ("fuck", "shit")
STEMS_START = ("cunt", "nigg", "bitch", "whore", "slut", "wank", "twat", "pussy", "fagg", "bastard", "asshole", "motherf", "cocksuck", "dickhead", "jizz", "blowjob", "skank", "dipshit")
NOT_STEMS = ("niggard",)
COMMON_RANK = 40_000


def common_ranks(path):
    """Rank (0 = most frequent) of every English word of en_full, same normalisation as the packer."""
    rank = {}
    for text, _count in pk.read_counts(path):
        w = pk.norm_en(text)
        if pk.EN_WORD.match(w) and w not in rank:
            rank[w] = len(rank)
    return rank


def keep_en(w, rank):
    r = rank.get(w)
    if r is not None and r < COMMON_RANK:
        return w in KEEP_COMMON
    if w in KEEP_COMMON:
        return True
    return (any(s in w for s in STEMS_ANYWHERE) or w.startswith(STEMS_START)) and not w.startswith(NOT_STEMS)


def words_of(path, norm, allow, shape):
    block = pk.Blocklist(pk.read_lines(path), norm)
    return sorted(w for w in block.words - allow if shape.match(w) and len(w) <= 24)


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    data = sys.argv[1]
    rank = common_ranks(os.path.join(data, "en", "en_full.txt.gz"))
    en = [w for w in words_of(os.path.join(data, "en", "en_offensive.txt.gz"), pk.norm_en, pk.EN_ALLOW, pk.EN_WORD) if keep_en(w, rank)]
    bn = words_of(os.path.join(data, "bn", "bn_offensive.txt.gz"), pk.norm_bn, pk.BN_ALLOW, pk.BN_WORD)
    body = "\n".join(en + bn) + "\n"
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write(body)
    sha = hashlib.sha256(body.encode("utf-8")).hexdigest()
    print(f"{len(en)} English + {len(bn)} Bangla words, {len(body.encode('utf-8'))} bytes, sha256 {sha}")


if __name__ == "__main__":
    main()
