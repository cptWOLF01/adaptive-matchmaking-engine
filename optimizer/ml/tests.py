import unittest
import experiment as ex
from pathlib import Path
import json
import numpy as np

class Tests(unittest.TestCase):
    def test_bounds(self):
        for i in range(3):
            p,_=ex.propose([{}]*i,np.random.default_rng(5))
            self.assertTrue(((p>=0)&(p<=1)).all())
            self.assertEqual(len(ex.config(p)),4)

    def test_policy_responds_to_reward(self):
        points=[ex.propose([{}]*i,None)[0] for i in range(3)]
        def next_point(scores):
            return ex.propose([dict(unit=x,reward=s) for x,s in zip(points,scores)],np.random.default_rng(9))[0]
        self.assertFalse(np.allclose(next_point([1,-1,-1]),next_point([-1,-1,1])))

    def test_recorded_results(self):
        out=ex.HERE/'runs'/'paired12'
        info=json.loads((out/'training.json').read_text())
        self.assertEqual(info['fingerprint'],ex.fingerprint())
        self.assertEqual(info['verifiedPredictions'],64)
        study=[json.loads(f.read_text()) for f in sorted(out.glob('cycle*.json'))]
        self.assertEqual(len(study),12)
        self.assertEqual(len({tuple(t['unit']) for t in study}),12)
        hold=json.loads((out/'final.json').read_text())
        for t in study:
            self.assertNotEqual(t['status'],'failed')
            self.assertTrue(set(hold['seeds']).isdisjoint(t['seeds']))
            self.assertTrue(set(hold['seeds']).isdisjoint(t.get('validation',{}).get('seeds',[])))
            if t['cycle']>3:self.assertIsNotNone(t['ei'])
        self.assertTrue(all(s>info['trainingSeeds'][1] for s in hold['seeds']))
        self.assertEqual(hold['retained'],bool(hold['eligible']) and hold['comparison']['pass'])
        check=ex.gate(ex.HERE,hold['baseRaw'],hold['trialRaw'],hold['seeds'])
        self.assertEqual(hold['comparison'],check['comparison'])
if __name__=='__main__':unittest.main()
